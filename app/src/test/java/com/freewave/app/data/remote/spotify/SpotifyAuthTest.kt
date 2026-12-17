package com.freewave.app.data.remote.spotify

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.preferences.SecureTokenVault
import com.freewave.app.ui.accounts.isAllowedSpotifyLoginUri
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SpotifyAuthTest {

    @Before
    fun resetWebPlayerCache() {
        SpotifyWebPlayer.clearCacheForTest()
    }

    @Test
    fun extractSpDcCookieHandlesRawValuesHeadersAndMissingCookies() {
        val raw = "AQD_sample_spotify_cookie_1234567890"
        assertEquals(raw, SpotifyAuthRepository.extractSpDcCookie(raw))
        assertEquals(
            raw,
            SpotifyAuthRepository.extractSpDcCookie("sp_t=abc; sp_dc=$raw; sp_key=xyz;"),
        )
        assertNull(SpotifyAuthRepository.extractSpDcCookie("sp_t=abc; sp_key=xyz;"))
        assertNull(SpotifyAuthRepository.extractSpDcCookie("short"))
        assertNull(SpotifyAuthRepository.extractSpDcCookie("   "))
    }

    @Test
    fun spotifyWebPlayerParsesScriptsSecretsHashesAndComputesTotp() {
        val html = """
            <html>
              <script src="https://open.spotifycdn.com/cdn/build/web-player/vendor~web-player.abc123.js"></script>
              <script src="https://open.spotifycdn.com/cdn/build/web-player/web-player.def456.mjs"></script>
            </html>
        """.trimIndent()

        val scripts = SpotifyWebPlayer.parseScripts(html)
        assertEquals(
            listOf(
                "https://open.spotifycdn.com/cdn/build/web-player/vendor~web-player.abc123.js",
                "https://open.spotifycdn.com/cdn/build/web-player/web-player.def456.mjs",
            ),
            scripts,
        )

        val bundleJs = """
            const a = {secret:'abc',version:12};
            const b = {secret:"xyz\'1",version:42};
            "canvas","query","0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        """.trimIndent()

        val secrets = SpotifyWebPlayer.parseSecrets(bundleJs)
        assertEquals(2, secrets.size)
        assertEquals(42, secrets.first().version)
        assertEquals("xyz'1", secrets.first().value)
        assertEquals(
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            SpotifyWebPlayer.parseQueryHash(bundleJs, SpotifyWebPlayer.CANVAS_OPERATION),
        )

        val keyBytes = SpotifyWebPlayer.deriveSecretKeyBytes(secrets.first())
        val otpA = SpotifyWebPlayer.generateOtp(keyBytes, 1_700_000_010L)
        val otpB = SpotifyWebPlayer.generateOtp(keyBytes, 1_700_000_019L)
        val otpNextWindow = SpotifyWebPlayer.generateOtp(keyBytes, 1_700_000_045L)

        assertEquals(6, otpA.length)
        assertTrue(otpA.all { it.isDigit() })
        assertEquals(otpA, otpB)
        assertFalse(otpA == otpNextWindow)
    }

    @Test
    fun spotifyAuthRepositoryCompletesHandshakeAndRejectsAnonymousSession() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val vault = SecureTokenVault(context).apply { clearSpotifySession() }

        val validToken = "BQA_" + "a".repeat(96)
        var transportCalls = 0
        var returnAnonymous = false

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    val body: String
                    var code = 200
                    when {
                        url == "https://open.spotify.com/" -> {
                            body = """<script src="https://open.spotifycdn.com/cdn/build/web-player/web-player.test.js"></script>"""
                        }
                        url.endsWith("web-player.test.js") -> {
                            body = """var s={secret:"testSecret123",version:77};"canvas","query","aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";"""
                        }
                        url.startsWith("https://open.spotify.com/api/server-time") -> {
                            body = """{"serverTime":1700000010}"""
                        }
                        url.startsWith("https://open.spotify.com/api/token") -> {
                            if (returnAnonymous) {
                                body = """{"accessToken":"guest_token","isAnonymous":true}"""
                            } else if (url.contains("reason=transport")) {
                                transportCalls++
                                body = """{"accessToken":"stub","isAnonymous":false}"""
                            } else {
                                body = """{"accessToken":"$validToken","accessTokenExpirationTimestampMs":4102444800000,"isAnonymous":false}"""
                            }
                        }
                        url == "https://clienttoken.spotify.com/v1/clienttoken" -> {
                            body = """{"granted_token":{"token":"client_tok_abc123","expires_after_seconds":7200}}"""
                        }
                        else -> {
                            code = 404
                            body = "{}"
                        }
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                },
            )
            .build()

        val repo = SpotifyAuthRepository(okHttpClient = okHttp, tokenStore = vault)
        val outcome = repo.connectWithSpDc("sp_dc=AQD_valid_cookie_value_999999")
        assertTrue(outcome is SpotifyAuthOutcome.Connected)
        val connected = outcome as SpotifyAuthOutcome.Connected
        assertEquals(validToken, connected.personalToken)
        assertEquals("client_tok_abc123", connected.clientToken)
        assertEquals(1, transportCalls)
        assertTrue(vault.sessionState.value.spotifyConnected)
        assertEquals("AQD_valid_cookie_value_999999", vault.getSpotifySpDc())
        assertEquals(validToken, repo.getPersonalToken())

        // Anonymous session rejection must not save rejected cookie
        vault.clearSpotifySession()
        assertFalse(vault.sessionState.value.spotifyConnected)
        returnAnonymous = true
        val rejected = repo.connectWithSpDc("AQD_expired_cookie_value_999999")
        assertEquals(SpotifyAuthOutcome.SessionRejected, rejected)
        assertFalse(vault.sessionState.value.spotifyConnected)
        assertNull(vault.getSpotifySpDc())
    }

    @Test
    fun spotifyLoginWebViewHostAllowlistBlocksCleartextAndUntrustedHosts() {
        assertTrue(isAllowedSpotifyLoginUri("https", "accounts.spotify.com"))
        assertTrue(isAllowedSpotifyLoginUri("https", "open.spotify.com"))
        assertTrue(isAllowedSpotifyLoginUri("https", "accounts.google.com"))
        assertFalse(isAllowedSpotifyLoginUri("http", "accounts.spotify.com"))
        assertFalse(isAllowedSpotifyLoginUri("file", "accounts.spotify.com"))
        assertFalse(isAllowedSpotifyLoginUri("https", "evil-phishing-spotify.com"))
        assertFalse(isAllowedSpotifyLoginUri("https", ""))
    }
}
