package com.freewave.app.playback.source

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.local.FreeWaveDatabase
import com.freewave.app.data.preferences.AccountSessionState
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.TokenCredentialStore
import com.freewave.app.data.remote.spotify.SpotifyToYtmMatcher
import com.freewave.app.data.remote.ytm.InnerTubeApi
import com.freewave.app.data.remote.ytm.InnerTubeClientProfile
import com.freewave.app.data.remote.ytm.YtmRepository
import com.freewave.app.data.repository.LibraryRepository
import com.freewave.app.playback.PlaybackTrack
import com.freewave.app.playback.RepeatMode
import com.freewave.app.playback.service.FreeWavePlaybackService
import com.freewave.app.playback.toMediaItem
import com.freewave.app.playback.toPlaybackTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PlaybackLatencyAndHealingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun fastStartLoadControlUsesLowStartAndRebufferThresholds() {
        val loadControl = FreeWavePlaybackService.buildFastStartLoadControl()
        assertEquals(300, FreeWavePlaybackService.FAST_START_PLAYBACK_BUFFER_MS)
        assertEquals(750, FreeWavePlaybackService.FAST_START_REBUFFER_BUFFER_MS)
        assertEquals(5_000_000L, loadControl.getBackBufferDurationUs(PlayerId.UNSET))
    }

    @Test
    fun playbackTrackRoundTripPreservesDurationAndSpotifyIdThroughMediaItemExtras() {
        val original = PlaybackTrack(
            id = "spotify:sp_heal_art",
            title = "Midnight City",
            artist = "M83",
            album = "Hurry Up",
            uri = "ytm://yt_broken_art",
            artworkUri = "https://img.example/m83.jpg",
            durationMs = 243_000L,
            ytmVideoId = "yt_broken_art",
            spotifyId = "sp_heal_art",
        )
        val roundTripped = original.toMediaItem().toPlaybackTrack()
        assertEquals(original.id, roundTripped.id)
        assertEquals(243_000L, roundTripped.durationMs)
        assertEquals("sp_heal_art", roundTripped.spotifyId)
        assertEquals("yt_broken_art", roundTripped.ytmVideoId)
    }

    @Test
    fun okHttpStreamUrlProberExecutesHeadAndOneMibGateProbesConcurrently() = runBlocking {
        // CyclicBarrier(2) blocks unless BOTH 0..1023 and 1 MiB probes are in-flight simultaneously.
        val barrier = CyclicBarrier(2)
        val rangesSeen = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val qRange = req.url.queryParameter("range").orEmpty()
                    rangesSeen += qRange
                    barrier.await(3, TimeUnit.SECONDS)
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(ByteArray(1024).toResponseBody("audio/webm".toMediaType()))
                        .build()
                },
            )
            .build()

        val prober = OkHttpStreamUrlProber(client)
        val playable = prober.isPlayable(
            url = "https://rr2---sn.googlevideo.com/videoplayback?itag=251&clen=4156284",
            headers = mapOf("User-Agent" to "UA"),
        )
        assertTrue(playable)
        assertTrue(rangesSeen.contains("0-1023"))
        assertTrue(rangesSeen.contains("1048576-1049599"))
    }

    @Test
    fun hybridYtmStreamProviderRacesStalledPrimaryAndFlagsUnplayable() = runTest {
        val prefs = createPrefsRepo(this)
        val racingApi = object : InnerTubeApi {
            override suspend fun getOrFetchVisitorData(): String = "v_race"
            override suspend fun browse(browseId: String, params: String?, continuation: String?) = "{}"
            override suspend fun search(query: String, params: String?, continuation: String?) = "{}"
            override suspend fun next(videoId: String?, playlistId: String?, continuation: String?) = "{}"
            override suspend fun player(
                videoId: String,
                profile: InnerTubeClientProfile,
                visitorData: String?,
                poToken: String?,
            ): String = when (profile) {
                InnerTubeClientProfile.VISIONOS -> {
                    delay(1_500L)
                    """{ "playabilityStatus": { "status": "OK" }, "streamingData": { "adaptiveFormats": [{ "itag": 251, "mimeType": "audio/webm", "bitrate": 160000, "url": "https://cdn.example/slow_visionos.opus?expire=2000000000" }] } }"""
                }
                InnerTubeClientProfile.IOS -> {
                    delay(1_500L)
                    """{ "playabilityStatus": { "status": "LOGIN_REQUIRED", "reason": "slow fail" } }"""
                }
                InnerTubeClientProfile.ANDROID -> {
                    delay(20L)
                    """{ "playabilityStatus": { "status": "OK" }, "streamingData": { "adaptiveFormats": [{ "itag": 251, "mimeType": "audio/webm", "bitrate": 160000, "url": "https://cdn.example/fast_android.opus?expire=2000000000" }] } }"""
                }
                else -> """{ "playabilityStatus": { "status": "ERROR" } }"""
            }
        }

        val provider = HybridYtmStreamProvider.withHedgeDelayForTest(
            innerTubeApi = racingApi,
            poTokenSource = PoTokenSource { null },
            fallbackExtractor = AudioFallbackExtractor { emptyList() },
            preferencesRepository = prefs,
            primaryHedgeDelayMs = 60L,
        )

        val resolved = provider.resolveStreamUri("vid_stalled_primary")
        assertEquals("https://cdn.example/fast_android.opus?expire=2000000000", resolved.toString())

        val unplayableApi = object : InnerTubeApi {
            override suspend fun getOrFetchVisitorData(): String = "v"
            override suspend fun browse(browseId: String, params: String?, continuation: String?) = "{}"
            override suspend fun search(query: String, params: String?, continuation: String?) = "{}"
            override suspend fun next(videoId: String?, playlistId: String?, continuation: String?) = "{}"
            override suspend fun player(
                videoId: String,
                profile: InnerTubeClientProfile,
                visitorData: String?,
                poToken: String?,
            ) = """{ "playabilityStatus": { "status": "UNPLAYABLE", "reason": "Art track locked" } }"""
        }
        val failingProvider = HybridYtmStreamProvider.withHedgeDelayForTest(
            innerTubeApi = unplayableApi,
            poTokenSource = PoTokenSource { null },
            fallbackExtractor = AudioFallbackExtractor { emptyList() },
            preferencesRepository = prefs,
            primaryHedgeDelayMs = 20L,
        )
        try {
            failingProvider.resolveStream("vid_locked_art", forceHighQuality = false)
            fail("Expected YtmStreamResolutionException")
        } catch (ex: YtmStreamResolutionException) {
            assertTrue(ex.isUnplayable)
        }
    }

    @Test
    fun chunkedRangeDataSourcePerformsHotHttp403FailoverMidStream() {
        val fullPayload = ByteArray(1000) { idx -> ((idx * 37) and 0xFF).toByte() }
        val staleHost = "rr1---stale.googlevideo.com"
        val freshHost = "rr2---fresh.googlevideo.com"
        val failoverInvocations = AtomicInteger(0)

        val fakeUpstream = object : DataSource {
            private var openUri: Uri? = null
            private var slice: ByteArray = ByteArray(0)
            private var offset = 0

            override fun addTransferListener(transferListener: TransferListener) {}

            override fun open(dataSpec: DataSpec): Long {
                openUri = dataSpec.uri
                val range = dataSpec.uri.getQueryParameter("range").orEmpty().split('-')
                val start = range[0].toInt()
                val endInclusive = range[1].toInt()
                // Simulate YouTube CDN HTTP 403 rejecting the 2nd chunk on stale IP-bound host
                if (dataSpec.uri.host == staleHost && start >= 500) {
                    throw HttpDataSource.InvalidResponseCodeException(
                        403,
                        "Forbidden",
                        null,
                        emptyMap(),
                        dataSpec,
                        ByteArray(0),
                    )
                }
                slice = fullPayload.copyOfRange(start, endInclusive + 1)
                offset = 0
                return slice.size.toLong()
            }

            override fun read(buffer: ByteArray, dstOffset: Int, length: Int): Int {
                if (offset >= slice.size) return C.RESULT_END_OF_INPUT
                val count = minOf(length, slice.size - offset)
                System.arraycopy(slice, offset, buffer, dstOffset, count)
                offset += count
                return count
            }

            override fun getUri(): Uri? = openUri
            override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()
            override fun close() {}
        }

        val chunked = ChunkedRangeDataSource(
            upstream = fakeUpstream,
            chunkSizeBytes = 500L,
            onHotFailover = { failedSpec, code ->
                assertEquals(403, code)
                failoverInvocations.incrementAndGet()
                failedSpec.buildUpon()
                    .setUri(Uri.parse("https://$freshHost/videoplayback?itag=251&clen=1000"))
                    .build()
            },
        )

        chunked.open(
            DataSpec.Builder()
                .setUri(Uri.parse("https://$staleHost/videoplayback?itag=251&clen=1000"))
                .setKey("ytm:vid_403_mid")
                .build(),
        )
        val buffer = ByteArray(128)
        val collected = mutableListOf<Byte>()
        while (true) {
            val read = chunked.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            for (i in 0 until read) collected += buffer[i]
        }
        chunked.close()

        assertEquals(1, failoverInvocations.get())
        assertArrayEquals(fullPayload, collected.toByteArray())
    }

    @Test
    fun queuePreWarmerWarmsOnWifiAnd5GAndHonorsDataSaverAndOfflineMode() = runTest {
        val prefs = createPrefsRepo(this)
        val warmedVideos = CopyOnWriteArrayList<String>()
        val streamProvider = object : YtmStreamProvider {
            override suspend fun resolveStreamUri(videoId: String): Uri {
                warmedVideos += videoId
                return Uri.parse("https://cdn.example/$videoId.opus")
            }
        }
        val bridge = SpotifyAudioBridge { spotifyId, _, _, _ -> "yt_mapped_$spotifyId" }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val monitor = NetworkResilienceMonitor(context, OkHttpClient(), streamProvider)
        val preWarmer = QueuePreWarmer(streamProvider, bridge, prefs, monitor)

        val queue = listOf(
            PlaybackTrack(id = "cur", title = "Current", artist = "A", uri = "ytm://cur_vid", durationMs = 180_000L),
            PlaybackTrack(id = "nxt1", title = "Next 1", artist = "B", uri = "ytm://next_vid_1", durationMs = 200_000L),
            PlaybackTrack(
                id = "spotify:sp2",
                title = "Next 2",
                artist = "C",
                uri = "spotify://sp2?title=Next%202&artist=C&durationMs=210000",
                durationMs = 210_000L,
                spotifyId = "sp2",
            ),
            PlaybackTrack(id = "nxt3", title = "Skip Beyond Lookahead", artist = "D", uri = "ytm://next_vid_3", durationMs = 190_000L),
        )

        // Default: metered 5G pre-warming works cleanly for lookahead=2
        monitor.overrideConnectivityForTest(available = true, unmetered = false)
        assertEquals(2, preWarmer.prewarmUpcomingNow(queue, currentIndex = 0, repeatMode = RepeatMode.OFF))
        assertEquals(listOf("next_vid_1", "yt_mapped_sp2"), warmedVideos.toList())

        // Data Saver enabled while on metered 5G: blocked
        warmedVideos.clear()
        prefs.setPrewarmWifiOnly(true)
        assertEquals(0, preWarmer.prewarmUpcomingNow(queue, currentIndex = 0, repeatMode = RepeatMode.OFF))
        assertTrue(warmedVideos.isEmpty())

        // Switch to unmetered Wi-Fi with Data Saver still ON: resumes warming
        monitor.overrideConnectivityForTest(available = true, unmetered = true)
        assertEquals(2, preWarmer.prewarmUpcomingNow(queue, currentIndex = 0, repeatMode = RepeatMode.OFF))
        assertEquals(listOf("next_vid_1", "yt_mapped_sp2"), warmedVideos.toList())

        // Offline-only mode always blocks pre-warming even on Wi-Fi
        warmedVideos.clear()
        prefs.setOfflineOnly(true)
        assertEquals(0, preWarmer.prewarmUpcomingNow(queue, currentIndex = 0, repeatMode = RepeatMode.OFF))
    }

    @Test
    fun unplayableTrackHealerSwapsToPlayableAudioAndPersistsSpotifyMapping() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(context, FreeWaveDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val searchApi = object : InnerTubeApi {
                override suspend fun getOrFetchVisitorData(): String? = null
                override suspend fun browse(browseId: String, params: String?, continuation: String?) = "{}"
                override suspend fun next(videoId: String?, playlistId: String?, continuation: String?) = "{}"
                override suspend fun player(
                    videoId: String,
                    profile: InnerTubeClientProfile,
                    visitorData: String?,
                    poToken: String?,
                ) = "{}"

                override suspend fun search(query: String, params: String?, continuation: String?): String = """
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
                                                "playlistItemData": { "videoId": "yt_art_locked" },
                                                "flexColumns": [
                                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Starboy" }] } } },
                                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Song • The Weeknd • 3:50" }] } } }
                                                ]
                                              }
                                            },
                                            {
                                              "musicResponsiveListItemRenderer": {
                                                "playlistItemData": { "videoId": "yt_also_blocked" },
                                                "flexColumns": [
                                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Starboy" }] } } },
                                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Song • The Weeknd • 3:50" }] } } }
                                                ]
                                              }
                                            },
                                            {
                                              "musicResponsiveListItemRenderer": {
                                                "playlistItemData": { "videoId": "yt_clean_video_audio" },
                                                "flexColumns": [
                                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Starboy (Official Audio)" }] } } },
                                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Video • The Weeknd • 3:51" }] } } }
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
            }

            val libraryRepo = LibraryRepository(db.trackDao(), db.playlistDao(), db.historyDao())
            val ytmRepo = YtmRepository(searchApi, libraryRepo, FakeTokenStore())
            val matcher = SpotifyToYtmMatcher(ytmRepo)
            val spotifyResolver = SpotifyAudioResolver(db.trackDao(), matcher)

            val selectiveStreamProvider = object : YtmStreamProvider {
                override suspend fun resolveStreamUri(videoId: String): Uri = when (videoId) {
                    "yt_art_locked", "yt_also_blocked" -> throw YtmStreamResolutionException(
                        "Art track locked",
                        isUnplayable = true,
                    )
                    "yt_clean_video_audio" -> Uri.parse("https://cdn.example/starboy_clean.opus")
                    else -> throw YtmStreamResolutionException("Unknown")
                }
            }

            val healer = UnplayableTrackHealer(ytmRepo, selectiveStreamProvider, spotifyResolver)
            val brokenTrack = PlaybackTrack(
                id = "spotify:sp_starboy",
                title = "Starboy",
                artist = "The Weeknd",
                uri = "spotify://sp_starboy?title=Starboy&artist=The%20Weeknd&durationMs=230000",
                artworkUri = "https://img.example/starboy.jpg",
                durationMs = 230_000L,
                ytmVideoId = "yt_art_locked",
                spotifyId = "sp_starboy",
            )

            val healed = healer.healTrack(brokenTrack, failedVideoId = "yt_art_locked")
            assertNotNull(healed)
            assertEquals("ytm://yt_clean_video_audio", healed!!.uri)
            assertEquals("yt_clean_video_audio", healed.ytmVideoId)
            assertEquals("Starboy", healed.title)
            assertEquals("https://img.example/starboy.jpg", healed.artworkUri)
            assertEquals("yt_clean_video_audio", db.trackDao().getBySpotifyId("sp_starboy")?.ytmVideoId)
        } finally {
            db.close()
        }
    }

    private fun createPrefsRepo(scope: TestScope): PreferencesRepository =
        PreferencesRepository(
            PreferenceDataStoreFactory.create(
                scope = TestScope(UnconfinedTestDispatcher(scope.testScheduler)),
                produceFile = { tempFolder.newFile("latency_prefs_${System.nanoTime()}.preferences_pb") },
            ),
        )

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
