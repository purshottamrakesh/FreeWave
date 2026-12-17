package com.freewave.app.data.remote.spotify

import android.app.Application
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.local.FreeWaveDatabase
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.preferences.AccountSessionState
import com.freewave.app.data.preferences.DefaultMusicSource
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.TokenCredentialStore
import com.freewave.app.data.preferences.resolveEffectiveMusicSource
import com.freewave.app.data.remote.ytm.InnerTubeApi
import com.freewave.app.data.remote.ytm.InnerTubeClientProfile
import com.freewave.app.data.remote.ytm.YtmBrowseDetail
import com.freewave.app.data.remote.ytm.YtmItemKind
import com.freewave.app.data.remote.ytm.YtmRepository
import com.freewave.app.data.remote.ytm.YtmSearchFilter
import com.freewave.app.data.repository.LibraryRepository
import com.freewave.app.playback.source.OfflineOnlyException
import com.freewave.app.playback.source.SpotifyAudioBridge
import com.freewave.app.playback.source.SpotifyAudioResolver
import com.freewave.app.playback.source.StreamUriResolver
import com.freewave.app.playback.source.YtmStreamProvider
import com.freewave.app.playback.toPlaybackTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DefaultSourceAndAudioResolverTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun defaultMusicSourcePreferenceAndEffectiveFallback() = runTest {
        val repo = PreferencesRepository(
            PreferenceDataStoreFactory.create(
                scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
                produceFile = { tempFolder.newFile("source_prefs.preferences_pb") },
            ),
        )

        assertEquals(DefaultMusicSource.YTM, repo.preferences.first().defaultMusicSource)
        assertEquals(
            DefaultMusicSource.YTM,
            resolveEffectiveMusicSource(DefaultMusicSource.SPOTIFY, spotifyConnected = false),
        )

        repo.setDefaultMusicSource(DefaultMusicSource.SPOTIFY)
        assertEquals(DefaultMusicSource.SPOTIFY, repo.preferences.first().defaultMusicSource)
        assertEquals(
            DefaultMusicSource.SPOTIFY,
            resolveEffectiveMusicSource(DefaultMusicSource.SPOTIFY, spotifyConnected = true),
        )
    }

    @Test
    fun spotifyAudioResolverCachesInMemoryPersistsInRoomAndSupportsOverride() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(context, FreeWaveDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            var searchCount = 0
            val fakeInnerTube = object : InnerTubeApi {
                override suspend fun getOrFetchVisitorData(): String? = null
                override suspend fun browse(browseId: String, params: String?, continuation: String?) = "{}"
                override suspend fun next(videoId: String?, playlistId: String?, continuation: String?) = "{}"
                override suspend fun player(
                    videoId: String,
                    profile: InnerTubeClientProfile,
                    visitorData: String?,
                    poToken: String?,
                ) = "{}"

                override suspend fun search(query: String, params: String?, continuation: String?): String {
                    searchCount++
                    return sampleYtmSearchResponse(
                        videoId = "yt_match_42",
                        title = "Blinding Lights",
                        artist = "The Weeknd",
                        durationText = "3:20",
                    )
                }
            }
            val libraryRepo = LibraryRepository(db.trackDao(), db.playlistDao(), db.historyDao())
            val ytmRepo = YtmRepository(fakeInnerTube, libraryRepo, FakeTokenStore())
            val matcher = SpotifyToYtmMatcher(ytmRepo)
            val resolver = SpotifyAudioResolver(db.trackDao(), matcher)

            val firstVideoId = resolver.resolveYtmVideoId(
                spotifyId = "sp_track_1",
                titleHint = "Blinding Lights",
                artistHint = "The Weeknd",
                durationMsHint = 200_000L,
            )
            assertEquals("yt_match_42", firstVideoId)
            assertEquals(1, searchCount)

            val persisted = db.trackDao().getBySpotifyId("sp_track_1")
            assertNotNull(persisted)
            assertEquals(TrackSource.SPOTIFY, persisted?.source)
            assertEquals("yt_match_42", persisted?.ytmVideoId)

            val cachedInMemory = resolver.resolveYtmVideoId(
                spotifyId = "sp_track_1",
                titleHint = "Blinding Lights",
                artistHint = "The Weeknd",
                durationMsHint = 200_000L,
            )
            assertEquals("yt_match_42", cachedInMemory)
            assertEquals(1, searchCount)

            val freshResolver = SpotifyAudioResolver(db.trackDao(), matcher)
            val cachedInRoom = freshResolver.resolveYtmVideoId(
                spotifyId = "sp_track_1",
                titleHint = null,
                artistHint = null,
                durationMsHint = null,
            )
            assertEquals("yt_match_42", cachedInRoom)
            assertEquals(1, searchCount)

            freshResolver.overrideAudioMapping(
                spotifyId = "sp_track_1",
                trackEntityId = persisted?.id,
                newVideoId = "yt_override_99",
            )
            assertEquals(
                "yt_override_99",
                freshResolver.resolveYtmVideoId("sp_track_1", null, null, null),
            )
            assertEquals("yt_override_99", db.trackDao().getBySpotifyId("sp_track_1")?.ytmVideoId)
        } finally {
            db.close()
        }
    }

    @Test
    fun streamUriResolverResolvesSpotifyUriAndAssignsStableCacheKey() {
        var capturedTitle: String? = null
        var capturedArtist: String? = null
        var capturedDuration: Long? = null
        val bridge = object : SpotifyAudioBridge {
            override suspend fun resolveYtmVideoId(
                spotifyId: String,
                titleHint: String?,
                artistHint: String?,
                durationMsHint: Long?,
            ): String {
                capturedTitle = titleHint
                capturedArtist = artistHint
                capturedDuration = durationMsHint
                return "yt_dreams_77"
            }
        }
        val streamProvider = object : YtmStreamProvider {
            override suspend fun resolveStreamUri(videoId: String): Uri =
                Uri.parse("https://cdn.example.com/audio?v=$videoId")
        }
        val resolver = StreamUriResolver(
            ytmStreamProvider = streamProvider,
            isOfflineOnly = { false },
            spotifyAudioBridge = bridge,
        )

        val resolved = resolver.resolveDataSpec(
            DataSpec(Uri.parse("spotify://sp_abc?title=Dreams&artist=Fleetwood%20Mac&durationMs=257000")),
        )
        assertEquals("https://cdn.example.com/audio?v=yt_dreams_77", resolved.uri.toString())
        assertEquals("spotify:sp_abc", resolved.key)
        assertEquals("Dreams", capturedTitle)
        assertEquals("Fleetwood Mac", capturedArtist)
        assertEquals(257_000L, capturedDuration)
    }

    @Test(expected = OfflineOnlyException::class)
    fun streamUriResolverBlocksSpotifyUriWhenOfflineOnly() {
        val resolver = StreamUriResolver(
            ytmStreamProvider = object : YtmStreamProvider {
                override suspend fun resolveStreamUri(videoId: String): Uri = Uri.EMPTY
            },
            isOfflineOnly = { true },
            spotifyAudioBridge = object : SpotifyAudioBridge {
                override suspend fun resolveYtmVideoId(
                    spotifyId: String,
                    titleHint: String?,
                    artistHint: String?,
                    durationMsHint: Long?,
                ): String = "yt_unused"
            },
        )
        resolver.resolveDataSpec(DataSpec(Uri.parse("spotify://sp_abc?title=Dreams")))
    }

    @Test
    fun spotifyBrowseMappersConvertFeedsDetailsAndPlaybackTracksCleanly() {
        val track = SpotifyTrackItem(
            spotifyId = "sp_t1",
            title = "Midnight City",
            artists = "M83",
            artistId = "sp_art1",
            album = "Hurry Up, We're Dreaming",
            albumId = "sp_alb1",
            durationMs = 243_000L,
            artworkUrl = "https://i.scdn.co/image/art1",
        )
        val ytmTrack = track.toYtmTrackItem()
        assertEquals("sp_t1", ytmTrack.spotifyId)
        assertEquals("spotify:sp_t1", ytmTrack.cacheKey)
        assertEquals("spotify:artist:sp_art1", ytmTrack.artistBrowseId)
        assertEquals("spotify:album:sp_alb1", ytmTrack.albumBrowseId)

        val playbackTrack = track.toPlaybackTrack()
        assertEquals("spotify:sp_t1", playbackTrack.id)
        assertEquals("spotify:sp_t1", playbackTrack.cacheKey)
        assertEquals("sp_t1", playbackTrack.spotifyId)
        assertTrue(playbackTrack.uri.startsWith("spotify://sp_t1?"))

        val cachedPlaybackTrack = track.toPlaybackTrack(cachedYtmVideoId = "yt_cached_1")
        assertEquals("ytm://yt_cached_1", cachedPlaybackTrack.uri)

        val artistDetail: YtmBrowseDetail = SpotifyArtistDetail(
            artist = SpotifyArtistItem(
                spotifyArtistId = "sp_art1",
                name = "M83",
                genres = listOf("synthpop", "shoegaze"),
            ),
            topTracks = listOf(track),
            albums = listOf(SpotifyAlbumItem("sp_alb1", "Hurry Up", "M83", "2011")),
        ).toYtmBrowseDetail()
        assertEquals(YtmItemKind.ARTIST, artistDetail.kind)
        assertEquals("spotify:artist:sp_art1", artistDetail.browseId)
        assertEquals(1, artistDetail.tracks.size)
        assertEquals(1, artistDetail.sections.size)

        val searchMapped = SpotifySearchResults(
            tracks = listOf(track),
            artists = listOf(SpotifyArtistItem("sp_art1", "M83")),
        ).toYtmSearchResults(YtmSearchFilter.SONGS)
        assertEquals(1, searchMapped.tracks.size)
        assertEquals(0, searchMapped.artists.size)
    }

    private fun sampleYtmSearchResponse(
        videoId: String,
        title: String,
        artist: String,
        durationText: String,
    ): String = """
        {
          "contents": {
            "tabbedSearchResultsRenderer": {
              "tabs": [
                {
                  "tabRenderer": {
                    "content": {
                      "sectionListRenderer": {
                        "contents": [
                          {
                            "musicShelfRenderer": {
                              "title": { "runs": [{ "text": "Songs" }] },
                              "contents": [
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "playlistItemData": { "videoId": "$videoId" },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$title" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Song • $artist • $durationText" }] } } }
                                    ]
                                  }
                                }
                              ]
                            }
                          }
                        ]
                      }
                    }
                  }
                }
              ]
            }
          }
        }
    """.trimIndent()

    private class FakeTokenStore : TokenCredentialStore {
        private val state = MutableStateFlow(AccountSessionState())
        override val sessionState: StateFlow<AccountSessionState> = state
        override fun getYtmCookieHeader(): String? = null
        override fun saveYtmSession(cookieHeader: String, accountLabel: String) {}
        override fun markYtmSynced(timestampMs: Long) {}
        override fun clearYtmSession() {}
        override fun getSpotifyAccessToken(): String? = null
        override fun saveSpotifyAccessToken(token: String, accountLabel: String) {}
        override fun clearSpotifyAccessToken() {}
    }
}
