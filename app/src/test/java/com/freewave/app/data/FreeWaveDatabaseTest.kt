package com.freewave.app.data

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.local.BuiltInEqPresets
import com.freewave.app.data.local.FreeWaveDatabase
import com.freewave.app.data.local.entity.EqBandCodec
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistSource
import com.freewave.app.data.local.entity.PlaylistTrackCrossRef
import com.freewave.app.data.local.entity.SpatialProfile
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.local.entity.decodedBandGains
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.repository.EqRepository
import com.freewave.app.data.repository.LibraryRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FreeWaveDatabaseTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: FreeWaveDatabase
    private lateinit var libraryRepository: LibraryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(context, FreeWaveDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        libraryRepository = LibraryRepository(
            trackDao = db.trackDao(),
            playlistDao = db.playlistDao(),
            historyDao = db.historyDao(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun trackCrudAndLikeToggle() = runTest {
        val ytmTrack = TrackEntity(
            id = "ytm:abc123",
            source = TrackSource.YTM,
            ytmVideoId = "abc123",
            title = "Midnight Wave",
            artist = "FreeWave Artist",
            album = "Neon Nights",
            durationMs = 215_000L,
            isLiked = false,
        )
        val localTrack = TrackEntity(
            id = "local:42",
            source = TrackSource.LOCAL,
            localUri = "content://media/external/audio/media/42",
            title = "Acoustic Session",
            artist = "Indie Band",
            durationMs = 180_000L,
        )

        libraryRepository.upsertTracks(listOf(ytmTrack, localTrack))
        assertEquals("Midnight Wave", db.trackDao().getById("ytm:abc123")?.title)
        assertEquals(listOf("local:42"), libraryRepository.observeTracksBySource(TrackSource.LOCAL).first().map { it.id })

        val nowLiked = libraryRepository.toggleLike("ytm:abc123")
        assertTrue(nowLiked)
        assertEquals(listOf("ytm:abc123"), libraryRepository.observeLikedTracks().first().map { it.id })

        assertEquals(1, libraryRepository.searchLocalTracks("Midnight").size)
        db.trackDao().deleteById("ytm:abc123")
        assertNull(db.trackDao().getById("ytm:abc123"))
    }

    @Test
    fun orderedPlaylistQueriesPreserveAndReorderPositions() = runTest {
        val tracks = (1..3).map { idx ->
            TrackEntity(
                id = "ytm:t$idx",
                source = TrackSource.YTM,
                ytmVideoId = "t$idx",
                title = "Track $idx",
                artist = "Artist $idx",
                durationMs = 120_000L * idx,
            )
        }
        libraryRepository.upsertTracks(tracks)

        val playlist = PlaylistEntity(
            id = "pl:spotify:1",
            name = "Imported Mix",
            source = PlaylistSource.SPOTIFY_IMPORT,
            externalId = "37i9dQZF1DXcBWIGoYBM5M",
        )
        libraryRepository.upsertPlaylist(playlist)

        // Insert out of alphabetical order with explicit positions: Track 3 -> 0, Track 1 -> 1, Track 2 -> 2
        db.playlistDao().upsertCrossRefs(
            listOf(
                PlaylistTrackCrossRef(playlistId = playlist.id, trackId = "ytm:t2", position = 2),
                PlaylistTrackCrossRef(playlistId = playlist.id, trackId = "ytm:t3", position = 0),
                PlaylistTrackCrossRef(playlistId = playlist.id, trackId = "ytm:t1", position = 1),
            ),
        )

        val orderedIds = libraryRepository.observePlaylistTracks(playlist.id).first().map { it.id }
        assertEquals(listOf("ytm:t3", "ytm:t1", "ytm:t2"), orderedIds)

        // Move index 2 ("ytm:t2") to index 0
        libraryRepository.reorderPlaylistTrack(playlist.id, fromIndex = 2, toIndex = 0)
        assertEquals(
            listOf("ytm:t2", "ytm:t3", "ytm:t1"),
            libraryRepository.getPlaylistTracks(playlist.id).map { it.id },
        )

        // Append a 4th track
        val track4 = TrackEntity(
            id = "ytm:t4",
            source = TrackSource.YTM,
            ytmVideoId = "t4",
            title = "Track 4",
            artist = "Artist 4",
            durationMs = 200_000L,
        )
        libraryRepository.addTrackToPlaylist(playlist.id, track4)
        assertEquals(
            listOf("ytm:t2", "ytm:t3", "ytm:t1", "ytm:t4"),
            libraryRepository.getPlaylistTracks(playlist.id).map { it.id },
        )

        // Remove middle track and verify dense reordering remains consistent
        libraryRepository.removeTrackFromPlaylist(playlist.id, "ytm:t3")
        assertEquals(
            listOf("ytm:t2", "ytm:t1", "ytm:t4"),
            libraryRepository.getPlaylistTracks(playlist.id).map { it.id },
        )
    }

    @Test
    fun eqPresetsSeedProtectBuiltInsAndAllowCustom() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = this.backgroundScope,
            produceFile = { tempFolder.newFile("eq_prefs.preferences_pb") },
        )
        val eqRepo = EqRepository(db.eqPresetDao(), PreferencesRepository(dataStore))
        eqRepo.ensureSeeded()

        val seeded = eqRepo.observeAllPresets().first()
        assertEquals(BuiltInEqPresets.defaults().size, seeded.size)
        assertEquals(15, seeded.first().decodedBandGains().size)

        // Built-in presets cannot be deleted
        assertFalse(eqRepo.deleteCustomPreset(BuiltInEqPresets.DOLBY_SPATIAL_ID))
        assertNotNull(db.eqPresetDao().getById(BuiltInEqPresets.DOLBY_SPATIAL_ID))

        val custom = EqPresetEntity(
            id = "custom_iem",
            name = "My IEM Target",
            isBuiltIn = false,
            preAmpDb = -1.5f,
            bandGainsJson = EqBandCodec.encode(List(15) { if (it < 3) 3.0f else 0f }),
            stereoWidth = 1.2f,
            crossfeedLevel = 0.2f,
            compressorEnabled = false,
            spatialProfile = SpatialProfile.CUSTOM,
        )
        eqRepo.savePreset(custom)
        eqRepo.selectPreset(custom.id)
        assertEquals(custom.id, eqRepo.observeActivePreset().first()?.id)

        assertTrue(eqRepo.deleteCustomPreset(custom.id))
        assertNull(db.eqPresetDao().getById(custom.id))
        assertEquals(BuiltInEqPresets.FLAT_ID, eqRepo.observeActivePreset().first()?.id)
    }

    @Test
    fun searchAndPlayHistoryOrderByMostRecent() = runTest {
        val t1 = TrackEntity("ytm:1", TrackSource.YTM, "1", title = "One", artist = "A", durationMs = 1000)
        val t2 = TrackEntity("ytm:2", TrackSource.YTM, "2", title = "Two", artist = "B", durationMs = 2000)
        libraryRepository.recordPlay(t1)
        Thread.sleep(5)
        libraryRepository.recordPlay(t2)
        Thread.sleep(5)
        libraryRepository.recordPlay(t1)

        val recent = libraryRepository.observeRecentlyPlayed().first().map { it.id }
        assertEquals(listOf("ytm:1", "ytm:2"), recent)

        libraryRepository.recordSearch("lofi beats")
        Thread.sleep(5)
        libraryRepository.recordSearch("synthwave")
        val searches = libraryRepository.observeRecentSearches().first().map { it.query }
        assertEquals(listOf("synthwave", "lofi beats"), searches)
    }
}
