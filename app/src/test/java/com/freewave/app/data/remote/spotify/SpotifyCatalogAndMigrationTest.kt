package com.freewave.app.data.remote.spotify

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.local.FreeWaveDatabase
import com.freewave.app.data.local.entity.PlaylistSource
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.preferences.SecureTokenVault
import com.freewave.app.data.repository.LibraryRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SpotifyCatalogAndMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun resetWebPlayer() {
        SpotifyWebPlayer.clearCacheForTest()
    }

    @Test
    fun migration1To2PreservesAllUserDataAndAddsSpotifyTables() = runTest {
        val schemaFile = listOf(
            File("schemas/com.freewave.app.data.local.FreeWaveDatabase/1.json"),
            File("app/schemas/com.freewave.app.data.local.FreeWaveDatabase/1.json"),
        ).first { it.exists() }
        val schemaJson = Json.parseToJsonElement(schemaFile.readText()).jsonObject["database"]!!.jsonObject
        val dbFile = tempFolder.newFile("freewave_upgrade.db")

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            schemaJson["entities"]!!.jsonArray.forEach { entityElem ->
                val entityObj = entityElem.jsonObject
                val tableName = entityObj["tableName"]!!.jsonPrimitive.content
                val createSql = entityObj["createSql"]!!.jsonPrimitive.content
                    .replace("\${TABLE_NAME}", tableName)
                sqlite.execSQL(createSql)
                entityObj["indices"]?.jsonArray?.forEach { idxElem ->
                    val idxSql = idxElem.jsonObject["createSql"]!!.jsonPrimitive.content
                        .replace("\${TABLE_NAME}", tableName)
                    sqlite.execSQL(idxSql)
                }
            }
            sqlite.execSQL(
                """
                INSERT INTO tracks (id, source, ytmVideoId, localUri, spotifyId, title, artist, album, durationMs, artworkUrl, loudnessDb, isLiked, addedAt)
                VALUES ('ytm:saved_1', 'YTM', 'saved_1', '/sdcard/Music/FreeWave/saved.ogg', NULL, 'Instant Crush', 'Daft Punk', 'RAM', 337000, NULL, NULL, 1, 1700000000000)
                """.trimIndent(),
            )
            sqlite.execSQL(
                """
                INSERT INTO playlists (id, name, source, externalId, artworkUrl, syncedAt)
                VALUES ('pl_user_1', 'Roadtrip Mix', 'LOCAL', NULL, NULL, 1700000000000)
                """.trimIndent(),
            )
            sqlite.execSQL(
                """
                INSERT INTO playlist_track_cross_ref (playlistId, trackId, position, addedAt)
                VALUES ('pl_user_1', 'ytm:saved_1', 0, 1700000000000)
                """.trimIndent(),
            )
            sqlite.execSQL(
                """
                INSERT INTO eq_presets (id, name, isBuiltIn, preAmpDb, bandGainsJson, stereoWidth, crossfeedLevel, compressorEnabled, spatialProfile)
                VALUES ('eq_custom_1', 'My WH1000XM5', 0, -4.2, '[0,0,0,0,0,0,0,0,0,0,0,0,0,0,0]', 1.15, 0.2, 1, 'CUSTOM')
                """.trimIndent(),
            )
            sqlite.version = 1
        }

        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.databaseBuilder(context, FreeWaveDatabase::class.java, dbFile.absolutePath)
            .addMigrations(FreeWaveDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        try {
            val savedTrack = db.trackDao().getById("ytm:saved_1")
            assertNotNull(savedTrack)
            assertEquals("Instant Crush", savedTrack?.title)
            assertEquals("/sdcard/Music/FreeWave/saved.ogg", savedTrack?.localUri)
            assertTrue(savedTrack?.isLiked == true)

            val playlists = db.playlistDao().getTracksInPlaylist("pl_user_1")
            assertEquals(1, playlists.size)
            assertEquals("ytm:saved_1", playlists.first().id)

            val eqPreset = db.eqPresetDao().getById("eq_custom_1")
            assertNotNull(eqPreset)
            assertEquals("My WH1000XM5", eqPreset?.name)
        } finally {
            db.close()
        }
    }

    @Test
    fun spotifyWebApiClientAndLibraryRepositorySyncFullCatalogPreservingMappings() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val vault = SecureTokenVault(context).apply {
            clearSpotifySession()
            saveSpotifySpDc("AQD_valid_test_cookie_0123456789")
            saveSpotifyPersonalToken("BQA_" + "z".repeat(96), System.currentTimeMillis() + 3_600_000L)
            saveSpotifyClientToken("client_tok_xyz", System.currentTimeMillis() + 3_600_000L)
        }

        val db = Room.inMemoryDatabaseBuilder(context, FreeWaveDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val libraryRepo = LibraryRepository(db.trackDao(), db.playlistDao(), db.historyDao())

        // Pre-seed a previously resolved audio mapping & offline URI for a Spotify track
        db.trackDao().upsert(
            TrackEntity(
                id = "spotify:sp_t1",
                source = TrackSource.SPOTIFY,
                ytmVideoId = "ytm_cached_audio_1",
                localUri = "content://media/external/audio/media/55",
                spotifyId = "sp_t1",
                title = "Old Cached Name",
                artist = "Daft Punk",
                durationMs = 240_000L,
                isLiked = true,
            ),
        )

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    val body = when {
                        url.contains("/me/tracks") && url.contains("offset=0") -> """
                            {
                              "items": [
                                { "track": { "id": "sp_t1", "type": "track", "name": "Get Lucky", "duration_ms": 248000, "artists": [{"id":"art1","name":"Daft Punk"}], "album": {"id":"alb1","name":"RAM","images":[{"url":"https://i.scdn.co/ram.jpg"}]} } }
                              ],
                              "next": "https://api.spotify.com/v1/me/tracks?limit=50&offset=50"
                            }
                        """.trimIndent()
                        url.contains("/me/tracks") && url.contains("offset=50") -> """
                            {
                              "items": [
                                { "track": { "id": "sp_t2", "type": "track", "name": "Instant Crush", "duration_ms": 337000, "artists": [{"id":"art1","name":"Daft Punk"}], "album": {"id":"alb1","name":"RAM"} } }
                              ],
                              "next": null
                            }
                        """.trimIndent()
                        url.contains("/me/playlists") -> """
                            {
                              "items": [
                                { "id": "pl_sp_1", "name": "Night Drive", "owner": {"display_name":"Aditya"}, "images": [{"url":"https://i.scdn.co/pl1.jpg"}], "tracks": {"total":1} }
                              ],
                              "next": null
                            }
                        """.trimIndent()
                        url.contains("/playlists/pl_sp_1") -> """
                            {
                              "name": "Night Drive",
                              "images": [{"url":"https://i.scdn.co/pl1.jpg"}],
                              "tracks": {
                                "items": [
                                  { "track": { "id": "sp_t3", "type": "track", "name": "Midnight City", "duration_ms": 243000, "artists": [{"id":"art2","name":"M83"}], "album": {"id":"alb2","name":"HUWD"} } }
                                ],
                                "next": null
                              }
                            }
                        """.trimIndent()
                        url.contains("/me/following") -> """
                            {
                              "artists": {
                                "items": [
                                  { "id": "art1", "name": "Daft Punk", "genres": ["electronic","french house"], "followers": {"total": 9000000}, "images": [{"url":"https://i.scdn.co/daft.jpg"}] }
                                ],
                                "next": null
                              }
                            }
                        """.trimIndent()
                        url.contains("/me/albums") -> """
                            {
                              "items": [
                                { "album": { "id": "alb1", "name": "Random Access Memories", "release_date": "2013-05-17", "total_tracks": 13, "artists": [{"name":"Daft Punk"}], "images": [{"url":"https://i.scdn.co/ram.jpg"}] } }
                              ],
                              "next": null
                            }
                        """.trimIndent()
                        url.contains("/search") -> """
                            {
                              "tracks": { "items": [{ "id": "sp_t2", "type": "track", "name": "Instant Crush", "duration_ms": 337000, "artists": [{"id":"art1","name":"Daft Punk"}] }] },
                              "albums": { "items": [] },
                              "artists": { "items": [{ "id": "art1", "name": "Daft Punk", "genres": [] }] },
                              "playlists": { "items": [null, { "id": "pl_search_1", "name": "Synthwave", "tracks": {"total":20} }] }
                            }
                        """.trimIndent()
                        else -> "{}"
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                },
            )
            .build()

        try {
            val authRepo = SpotifyAuthRepository(okHttp, vault)
            val webApi = SpotifyWebApiClient(okHttp, authRepo)
            val syncRepo = SpotifyLibraryRepository(webApi, libraryRepo, db.spotifyCatalogDao(), db.trackDao(), vault)

            val summary = syncRepo.syncFullSpotifyLibrary().getOrThrow()
            assertEquals(2, summary.likedTrackCount)
            assertEquals(1, summary.syncedPlaylistCount)
            assertEquals(1, summary.followedArtistCount)
            assertEquals(1, summary.savedAlbumCount)

            val likedTracks = db.playlistDao().getTracksInPlaylist(SpotifyLibraryRepository.LIKED_SONGS_PLAYLIST_ID)
            assertEquals(listOf("Get Lucky", "Instant Crush"), likedTracks.map { it.title })

            // Existing audio mapping and local offline URI must be preserved across syncs
            val syncedTrack1 = db.trackDao().getById("spotify:sp_t1")
            assertEquals("ytm_cached_audio_1", syncedTrack1?.ytmVideoId)
            assertEquals("content://media/external/audio/media/55", syncedTrack1?.localUri)

            val artists = db.spotifyCatalogDao().observeFollowedArtists().first()
            assertEquals(1, artists.size)
            assertEquals("Daft Punk", artists.first().name)

            val albums = db.spotifyCatalogDao().observeSavedAlbums().first()
            assertEquals(1, albums.size)
            assertEquals("Random Access Memories", albums.first().name)

            val playlists = db.playlistDao().observeAll().first()
            assertTrue(playlists.any { it.source == PlaylistSource.SPOTIFY && it.name == "Liked Songs" })
            assertTrue(playlists.any { it.source == PlaylistSource.SPOTIFY && it.name == "Night Drive" })

            // Null entries in search playlists payload must not crash parsing
            val search = webApi.search("Instant Crush").getOrThrow()
            assertEquals(1, search.tracks.size)
            assertEquals(1, search.playlists.size)
            assertEquals("Synthwave", search.playlists.first().name)
        } finally {
            db.close()
        }
    }
}
