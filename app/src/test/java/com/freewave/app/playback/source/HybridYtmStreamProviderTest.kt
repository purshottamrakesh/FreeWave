package com.freewave.app.playback.source

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.data.remote.ytm.InnerTubeApi
import com.freewave.app.data.remote.ytm.InnerTubeClientProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class HybridYtmStreamProviderTest {

    private lateinit var tempFile: File
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var prefsRepo: PreferencesRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        tempFile = File(context.cacheDir, "test_hybrid_prefs_${System.nanoTime()}.preferences_pb")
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
    fun resolvesDirectIosFirstAndRespectsCacheAndInvalidation() = runBlocking {
        var playerCalls = 0
        val fakeApi = FakeInnerTubeApi { _, profile, _ ->
            playerCalls++
            assertEquals(InnerTubeClientProfile.IOS, profile)
            directOkPlayerJson("https://cdn.example/ios_direct.opus?expire=2000000000")
        }
        var newPipeCalls = 0
        val fakeNewPipe = AudioFallbackExtractor {
            newPipeCalls++
            emptyList()
        }
        val fakePo = PoTokenSource { null }

        val provider = HybridYtmStreamProvider(fakeApi, fakePo, fakeNewPipe, prefsRepo)

        val first = provider.resolveStreamUri("vid_direct")
        val second = provider.resolveStreamUri("vid_direct")
        assertEquals("https://cdn.example/ios_direct.opus?expire=2000000000", first.toString())
        assertEquals(first, second)
        assertEquals(1, playerCalls)
        assertEquals(0, newPipeCalls)

        provider.invalidate("vid_direct")
        provider.resolveStreamUri("vid_direct")
        assertEquals(2, playerCalls)
    }

    @Test
    fun fallsBackFromBlockedIosToAndroidClient() = runBlocking {
        val attemptedProfiles = mutableListOf<InnerTubeClientProfile>()
        val fakeApi = FakeInnerTubeApi { _, profile, _ ->
            attemptedProfiles += profile
            if (profile == InnerTubeClientProfile.ANDROID) {
                directOkPlayerJson("https://cdn.example/android_fallback.opus?expire=2000000000")
            } else {
                """{ "playabilityStatus": { "status": "LOGIN_REQUIRED", "reason": "Bot check" } }"""
            }
        }
        val provider = HybridYtmStreamProvider(
            innerTubeApi = fakeApi,
            poTokenSource = PoTokenSource { null },
            fallbackExtractor = AudioFallbackExtractor { emptyList() },
            preferencesRepository = prefsRepo,
        )

        val uri = provider.resolveStreamUri("vid_android_fallback")
        assertEquals("https://cdn.example/android_fallback.opus?expire=2000000000", uri.toString())
        assertEquals(listOf(InnerTubeClientProfile.IOS, InnerTubeClientProfile.ANDROID), attemptedProfiles)
    }

    @Test
    fun fallsBackToNewPipeWhenDirectClientsReturnSignatureCipher() = runBlocking {
        prefsRepo.setStreamingQuality(StreamingQuality.HIGH)

        val fakeApi = FakeInnerTubeApi { _, _, _ ->
            """
            {
              "playabilityStatus": { "status": "OK" },
              "streamingData": {
                "adaptiveFormats": [
                  { "itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 160000, "signatureCipher": "s=enc" }
                ]
              }
            }
            """.trimIndent()
        }
        var newPipeCalled = false
        val fakeNewPipe = AudioFallbackExtractor { videoId ->
            newPipeCalled = true
            listOf(
                AudioStreamCandidate("https://np.example/$videoId/low", 64, "audio/mp4"),
                AudioStreamCandidate("https://np.example/$videoId/hi", 160, "audio/webm; codecs=\"opus\""),
            )
        }

        val provider = HybridYtmStreamProvider(fakeApi, PoTokenSource { null }, fakeNewPipe, prefsRepo)
        val uri = provider.resolveStreamUri("vid_cipher")

        assertEquals(true, newPipeCalled)
        assertEquals("https://np.example/vid_cipher/hi", uri.toString())
    }

    @Test
    fun retriesWebRemixWithPoTokenWhenDirectAndNewPipeBlocked() = runBlocking {
        val fakeApi = FakeInnerTubeApi { _, profile, poToken ->
            if (profile == InnerTubeClientProfile.WEB_REMIX && poToken == "fresh_po_token") {
                directOkPlayerJson("https://cdn.example/web_remix_potoken.opus?expire=2000000000")
            } else {
                """{ "playabilityStatus": { "status": "LOGIN_REQUIRED", "reason": "Bot check" } }"""
            }
        }
        val fakeNewPipe = AudioFallbackExtractor { emptyList() }
        var forceRefreshed = false
        val fakePo = PoTokenSource { forceRefresh ->
            forceRefreshed = forceRefresh
            PoTokenBundle(visitorData = "visitor_123", poToken = "fresh_po_token")
        }

        val provider = HybridYtmStreamProvider(fakeApi, fakePo, fakeNewPipe, prefsRepo)
        val uri = provider.resolveStreamUri("vid_botguard")

        assertEquals(true, forceRefreshed)
        assertEquals("https://cdn.example/web_remix_potoken.opus?expire=2000000000", uri.toString())
    }

    @Test(expected = YtmStreamResolutionException::class)
    fun throwsExplicitResolutionExceptionWhenAllClientsFail() {
        runBlocking {
            val fakeApi = FakeInnerTubeApi { _, _, _ ->
                """{ "playabilityStatus": { "status": "UNPLAYABLE", "reason": "Geo blocked" } }"""
            }
            val provider = HybridYtmStreamProvider(
                innerTubeApi = fakeApi,
                poTokenSource = PoTokenSource { null },
                fallbackExtractor = AudioFallbackExtractor { emptyList() },
                preferencesRepository = prefsRepo,
            )
            provider.resolveStreamUri("vid_unavailable")
        }
    }

    private fun directOkPlayerJson(url: String): String = """
    {
      "playabilityStatus": { "status": "OK" },
      "streamingData": {
        "adaptiveFormats": [
          { "itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 160000, "url": "$url" }
        ]
      }
    }
    """.trimIndent()

    private class FakeInnerTubeApi(
        private val onPlayer: (String, InnerTubeClientProfile, String?) -> String,
    ) : InnerTubeApi {
        override suspend fun getOrFetchVisitorData(): String = "visitor_seed"
        override suspend fun browse(browseId: String, params: String?, continuation: String?): String = "{}"
        override suspend fun search(query: String, params: String?, continuation: String?): String = "{}"
        override suspend fun next(videoId: String?, playlistId: String?, continuation: String?): String = "{}"
        override suspend fun player(
            videoId: String,
            profile: InnerTubeClientProfile,
            visitorData: String?,
            poToken: String?,
        ): String = onPlayer(videoId, profile, poToken)
    }
}
