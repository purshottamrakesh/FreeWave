package com.freewave.app.playback.source

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.data.remote.ytm.InnerTubeApi
import com.freewave.app.data.remote.ytm.InnerTubeClientProfile
import com.freewave.app.playback.cache.OfflineDownloadRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class OfflineDownloadAndResilienceTest {

    private lateinit var tempFile: File
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var prefsRepo: PreferencesRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        tempFile = File(context.cacheDir, "test_dl_prefs_${System.nanoTime()}.preferences_pb")
        dataStoreScope = CoroutineScope(Dispatchers.IO + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { tempFile },
        )
        prefsRepo = PreferencesRepository(dataStore)
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
        tempFile.delete()
    }

    @Test
    fun offlineDownloadAlwaysResolvesHighestBitrateEvenUnderLowStreamingSetting() = runBlocking {
        prefsRepo.setStreamingQuality(StreamingQuality.LOW)

        val fakeApi = object : InnerTubeApi {
            override suspend fun getOrFetchVisitorData(): String = "v1"
            override suspend fun browse(browseId: String, params: String?, continuation: String?): String = "{}"
            override suspend fun search(query: String, params: String?, continuation: String?): String = "{}"
            override suspend fun next(videoId: String?, playlistId: String?, continuation: String?): String = "{}"
            override suspend fun player(
                videoId: String,
                profile: InnerTubeClientProfile,
                visitorData: String?,
                poToken: String?,
            ): String = """
            {
              "playabilityStatus": { "status": "OK" },
              "streamingData": {
                "adaptiveFormats": [
                  { "itag": 249, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 52000, "url": "https://cdn.example/low52.opus?expire=2000000000" },
                  { "itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 160000, "url": "https://cdn.example/high160.opus?expire=2000000000" }
                ]
              }
            }
            """.trimIndent()
        }

        val provider = HybridYtmStreamProvider(
            innerTubeApi = fakeApi,
            poTokenSource = PoTokenSource { null },
            fallbackExtractor = AudioFallbackExtractor { emptyList() },
            preferencesRepository = prefsRepo,
        )

        val streamResolver = StreamUriResolver(provider, isOfflineOnly = { false }, forceHighQuality = false)
        val downloadResolver = StreamUriResolver(provider, isOfflineOnly = { false }, forceHighQuality = true)

        val streamingSpec = streamResolver.resolveDataSpec(DataSpec(Uri.parse("ytm://track_99")))
        val downloadSpec = downloadResolver.resolveDataSpec(DataSpec(Uri.parse("ytm://track_99")))

        assertEquals("https://cdn.example/low52.opus?expire=2000000000", streamingSpec.uri.toString())
        assertEquals("https://cdn.example/high160.opus?expire=2000000000", downloadSpec.uri.toString())
        assertEquals("ytm:track_99", downloadSpec.key)
    }

    @Test
    fun loadErrorHandlingPolicyRetriesHttp403AndSocketFailuresAcrossNetworkSwitches() {
        val invalidated = mutableListOf<Pair<String, Boolean>>()
        val policy = FreeWaveLoadErrorHandlingPolicy { uri, isForbidden ->
            invalidated += uri to isForbidden
        }

        val dummySpec = DataSpec(Uri.parse("ytm://vid_switch"))
        val loadEvent = LoadEventInfo(1L, dummySpec, dummySpec.uri, emptyMap(), 1L, 0L, 0L)
        val mediaLoad = MediaLoadData(
            C.DATA_TYPE_MEDIA,
            C.TRACK_TYPE_AUDIO,
            null,
            C.SELECTION_REASON_UNKNOWN,
            null,
            0L,
            C.TIME_UNSET,
        )

        val forbiddenErr = HttpDataSource.InvalidResponseCodeException(
            403,
            "Forbidden",
            null,
            emptyMap(),
            dummySpec,
            ByteArray(0),
        )
        val retry403Delay = policy.getRetryDelayMsFor(
            LoadErrorHandlingPolicy.LoadErrorInfo(loadEvent, mediaLoad, forbiddenErr, 1),
        )
        assertTrue(retry403Delay > 0L)
        assertEquals(listOf("ytm://vid_switch" to true), invalidated)

        val transientIoDelay = policy.getRetryDelayMsFor(
            LoadErrorHandlingPolicy.LoadErrorInfo(loadEvent, mediaLoad, IOException("Network reset"), 2),
        )
        assertTrue(transientIoDelay > 0L)

        val offlineBlocked = policy.getRetryDelayMsFor(
            LoadErrorHandlingPolicy.LoadErrorInfo(loadEvent, mediaLoad, OfflineOnlyException("offline"), 1),
        )
        assertEquals(C.TIME_UNSET, offlineBlocked)

        val exhausted = policy.getRetryDelayMsFor(
            LoadErrorHandlingPolicy.LoadErrorInfo(
                loadEvent,
                mediaLoad,
                IOException("still down"),
                FreeWaveLoadErrorHandlingPolicy.MAX_RETRY_COUNT + 1,
            ),
        )
        assertEquals(C.TIME_UNSET, exhausted)
    }

    @Test
    fun sniffsAudioContainerAndSanitizesStorageFileNames() {
        val webmHeader = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x01, 0x00, 0x00, 0x00)
        assertEquals(".webm", OfflineDownloadRepository.sniffAudioContainer(webmHeader).extension)

        val m4aHeader = byteArrayOf(0x00, 0x00, 0x00, 0x20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
        assertEquals(".m4a", OfflineDownloadRepository.sniffAudioContainer(m4aHeader).extension)

        val oggHeader = byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(), 0x00)
        assertEquals(".ogg", OfflineDownloadRepository.sniffAudioContainer(oggHeader).extension)

        assertEquals(
            "Daft Punk - Instant_ Crush_.m4a",
            OfflineDownloadRepository.buildSanitizedFileName("Daft Punk", "Instant: Crush?", ".m4a"),
        )

        val webmTargets = OfflineDownloadRepository.buildMediaStoreExportTargets(
            fileName = "Daft Punk - Instant Crush.webm",
            mimeType = "audio/webm",
        )
        assertEquals("audio/x-matroska", webmTargets.first().mimeType)
        assertEquals("Daft Punk - Instant Crush.mka", webmTargets.first().displayName)
        assertEquals("Music/FreeWave", webmTargets.first().relativePath)
        assertTrue(webmTargets.any { it.mimeType == "video/webm" })

        val oggTargets = OfflineDownloadRepository.buildMediaStoreExportTargets(
            fileName = "Daft Punk - Instant Crush.ogg",
            mimeType = "audio/ogg",
        )
        assertEquals("audio/ogg", oggTargets.first().mimeType)
        assertEquals("Daft Punk - Instant Crush.ogg", oggTargets.first().displayName)
        assertEquals("Music/FreeWave", oggTargets.first().relativePath)
    }

    @Test
    fun chunkedRangeDataSourceSplitsGoogleVideoIntoBoundedChunksAndReassemblesExactPayload() {
        val fullPayload = ByteArray(1_300) { idx -> (idx % 251).toByte() }
        val openedRanges = mutableListOf<Pair<Long, Long>>()
        val fakeUpstream = object : androidx.media3.datasource.BaseDataSource(/* isNetwork = */ true) {
            private var pos = 0
            private var endExclusive = 0
            private var headers: Map<String, List<String>> = emptyMap()
            private var uri: Uri? = null

            override fun open(dataSpec: DataSpec): Long {
                transferInitializing(dataSpec)
                uri = dataSpec.uri
                val start = dataSpec.position.toInt()
                val reqLen = if (dataSpec.length > 0) dataSpec.length.toInt() else fullPayload.size - start
                pos = start.coerceIn(0, fullPayload.size)
                endExclusive = (pos + reqLen).coerceAtMost(fullPayload.size)
                openedRanges += dataSpec.position to dataSpec.length
                headers = mapOf(
                    "Content-Range" to listOf("bytes $pos-${(endExclusive - 1).coerceAtLeast(pos)}/${fullPayload.size}"),
                )
                transferStarted(dataSpec)
                return (endExclusive - pos).toLong()
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (pos >= endExclusive) return C.RESULT_END_OF_INPUT
                val toCopy = minOf(length, endExclusive - pos)
                System.arraycopy(fullPayload, pos, buffer, offset, toCopy)
                pos += toCopy
                return toCopy
            }

            override fun getUri(): Uri? = uri
            override fun getResponseHeaders(): Map<String, List<String>> = headers
            override fun close() {
                transferEnded()
            }
        }

        val chunked = ChunkedRangeDataSource(upstream = fakeUpstream, chunkSizeBytes = 500L)
        val totalLen = chunked.open(DataSpec(Uri.parse("https://rr1---sn.googlevideo.com/videoplayback?itag=251")))
        assertEquals(1_300L, totalLen)

        val collected = java.io.ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (true) {
            val n = chunked.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            collected.write(buf, 0, n)
        }
        chunked.close()

        assertTrue(fullPayload.contentEquals(collected.toByteArray()))
        assertEquals(listOf(0L to 500L, 500L to 500L, 1000L to 300L), openedRanges)
    }

    @Test
    fun chunkedRangeDataSourceUsesQueryRangeParamWhenClenIsPresent() {
        val fullPayload = ByteArray(1_300) { idx -> ((idx * 7 + 3) % 251).toByte() }
        val requestedUrls = mutableListOf<String>()
        val fakeUpstream = object : androidx.media3.datasource.BaseDataSource(/* isNetwork = */ true) {
            private var pos = 0
            private var endExclusive = 0
            private var uri: Uri? = null

            override fun open(dataSpec: DataSpec): Long {
                transferInitializing(dataSpec)
                uri = dataSpec.uri
                requestedUrls += dataSpec.uri.toString()
                assertEquals(0L, dataSpec.position)
                assertEquals(C.LENGTH_UNSET.toLong(), dataSpec.length)
                val rangeParam = dataSpec.uri.getQueryParameter("range")!!
                val parts = rangeParam.split('-')
                pos = parts[0].toInt()
                endExclusive = (parts[1].toInt() + 1).coerceAtMost(fullPayload.size)
                transferStarted(dataSpec)
                return (endExclusive - pos).toLong()
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (pos >= endExclusive) return C.RESULT_END_OF_INPUT
                val toCopy = minOf(length, endExclusive - pos)
                System.arraycopy(fullPayload, pos, buffer, offset, toCopy)
                pos += toCopy
                return toCopy
            }

            override fun getUri(): Uri? = uri
            override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()
            override fun close() {
                transferEnded()
            }
        }

        val chunked = ChunkedRangeDataSource(upstream = fakeUpstream, chunkSizeBytes = 500L)
        val totalLen = chunked.open(
            DataSpec(Uri.parse("https://rr1---sn.googlevideo.com/videoplayback?itag=251&range=0-1&clen=1300")),
        )
        assertEquals(1_300L, totalLen)

        val collected = java.io.ByteArrayOutputStream()
        val buf = ByteArray(300)
        while (true) {
            val n = chunked.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            collected.write(buf, 0, n)
        }
        chunked.close()

        assertTrue(fullPayload.contentEquals(collected.toByteArray()))
        assertEquals(
            listOf(
                "https://rr1---sn.googlevideo.com/videoplayback?itag=251&clen=1300&range=0-499",
                "https://rr1---sn.googlevideo.com/videoplayback?itag=251&clen=1300&range=500-999",
                "https://rr1---sn.googlevideo.com/videoplayback?itag=251&clen=1300&range=1000-1299",
            ),
            requestedUrls,
        )
    }
}
