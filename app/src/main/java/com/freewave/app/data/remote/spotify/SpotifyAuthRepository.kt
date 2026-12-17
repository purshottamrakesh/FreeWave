package com.freewave.app.data.remote.spotify

import android.util.Log
import com.freewave.app.data.preferences.TokenCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class ClientTokenRequest(
    val client_data: ClientData,
) {
    @Serializable
    data class ClientData(
        val client_version: String,
        val client_id: String,
        val js_sdk_data: JsSdkData,
    )

    @Serializable
    data class JsSdkData(
        val device_brand: String,
        val device_model: String,
        val os: String,
        val os_version: String,
        val device_id: String,
        val device_type: String,
    )
}

@Serializable
internal data class ClientTokenResponse(
    val granted_token: GrantedToken? = null,
) {
    @Serializable
    data class GrantedToken(
        val token: String? = null,
        val expires_after_seconds: Long? = null,
    )
}

@Serializable
internal data class SpotifyServerTimeResponse(
    val serverTime: Long? = null,
)

@Serializable
internal data class SpotifyPersonalTokenResponse(
    val accessToken: String? = null,
    val accessTokenExpirationTimestampMs: Long? = null,
    val isAnonymous: Boolean? = null,
)

data class SpotifyAuthTokens(
    val personalToken: String,
    val clientToken: String?,
)

sealed interface SpotifyAuthOutcome {
    data class Connected(val personalToken: String, val clientToken: String?) : SpotifyAuthOutcome
    data object SessionRejected : SpotifyAuthOutcome
    data class NetworkOrHandshakeFailed(val reason: String) : SpotifyAuthOutcome
}

/**
 * Manages $0 Spotify Web Player authentication using the user's encrypted `sp_dc` cookie:
 * - Acquires a short-lived `clienttoken.spotify.com` client token.
 * - Exchanges `sp_dc` + dynamic Web Player TOTP for a personal Web Player bearer token.
 */
@Singleton
class SpotifyAuthRepository @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val tokenStore: TokenCredentialStore,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    private val clientTokenMutex = Mutex()
    private val personalTokenMutex = Mutex()

    suspend fun getClientToken(forceRefresh: Boolean = false): String? = clientTokenMutex.withLock {
        withContext(Dispatchers.IO) {
            val cached = tokenStore.getSpotifyClientToken()
            val expiresAt = tokenStore.getSpotifyClientTokenExpiresAt()
            val now = System.currentTimeMillis()
            if (!forceRefresh && !cached.isNullOrBlank() && now < expiresAt - EXPIRY_GRACE_MS) {
                return@withContext cached
            }

            runCatching {
                val deviceId = tokenStore.getOrCreateSpotifyDeviceId()
                val reqBytes = json.encodeToString(
                    ClientTokenRequest(
                        client_data = ClientTokenRequest.ClientData(
                            client_version = SPOTIFY_APP_VERSION,
                            client_id = SPOTIFY_WEB_CLIENT_ID,
                            js_sdk_data = ClientTokenRequest.JsSdkData(
                                device_brand = "Apple",
                                device_model = "unknown",
                                os = "macos",
                                os_version = "10.15.7",
                                device_id = deviceId,
                                device_type = "computer",
                            ),
                        ),
                    ),
                ).toByteArray(Charsets.UTF_8)

                val request = Request.Builder()
                    .url(CLIENT_TOKEN_URL)
                    .header("User-Agent", CLIENT_TOKEN_UA)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .post(reqBytes.toRequestBody("application/json".toMediaType()))
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "Client token request returned HTTP ${response.code}")
                        return@withContext cached
                    }
                    val parsed = json.decodeFromString<ClientTokenResponse>(response.body.string())
                    val token = parsed.granted_token?.token?.takeIf { it.isNotBlank() } ?: return@withContext cached
                    val ttlSec = parsed.granted_token.expires_after_seconds ?: 7200L
                    tokenStore.saveSpotifyClientToken(token, System.currentTimeMillis() + ttlSec * 1_000L)
                    token
                }
            }.onFailure { err ->
                Log.w(TAG, "Client token request error: ${err.message}")
            }.getOrElse { cached }
        }
    }

    suspend fun getPersonalToken(forceRefresh: Boolean = false): String? = personalTokenMutex.withLock {
        withContext(Dispatchers.IO) {
            val spDc = tokenStore.getSpotifySpDc()
            if (spDc.isNullOrBlank()) return@withContext null

            val cached = tokenStore.getSpotifyPersonalToken()
            val expiresAt = tokenStore.getSpotifyPersonalTokenExpiresAt()
            val now = System.currentTimeMillis()
            if (!forceRefresh && !cached.isNullOrBlank() && now < expiresAt - EXPIRY_GRACE_MS) {
                return@withContext cached
            }

            when (val res = exchangeSpDcForToken(spDc)) {
                is SpotifyAuthOutcome.Connected -> res.personalToken
                SpotifyAuthOutcome.SessionRejected -> null
                is SpotifyAuthOutcome.NetworkOrHandshakeFailed -> cached
            }
        }
    }

    suspend fun getActiveTokens(): SpotifyAuthTokens? {
        val personal = getPersonalToken() ?: return null
        val client = getClientToken()
        return SpotifyAuthTokens(personalToken = personal, clientToken = client)
    }

    suspend fun connectWithSpDc(
        rawInput: String,
        accountLabel: String = "Spotify Account",
    ): SpotifyAuthOutcome = personalTokenMutex.withLock {
        withContext(Dispatchers.IO) {
            val spDc = extractSpDcCookie(rawInput)
                ?: return@withContext SpotifyAuthOutcome.NetworkOrHandshakeFailed("No sp_dc session cookie found.")

            when (val outcome = exchangeSpDcForToken(spDc)) {
                is SpotifyAuthOutcome.Connected -> {
                    tokenStore.saveSpotifySpDc(spDc, accountLabel)
                    val client = getClientToken()
                    SpotifyAuthOutcome.Connected(outcome.personalToken, client)
                }
                SpotifyAuthOutcome.SessionRejected -> SpotifyAuthOutcome.SessionRejected
                is SpotifyAuthOutcome.NetworkOrHandshakeFailed -> outcome
            }
        }
    }

    private suspend fun exchangeSpDcForToken(spDc: String): SpotifyAuthOutcome {
        val totp = computeTotp(spDc)
            ?: return SpotifyAuthOutcome.NetworkOrHandshakeFailed("Unable to acquire Spotify TOTP secret.")

        val transport = requestPersonalToken(spDc, totp, REASON_TRANSPORT)
        val init = if (transport.isUsable()) null else requestPersonalToken(spDc, totp, REASON_INIT)
        val chosen = listOfNotNull(transport, init).firstOrNull { it.isUsable() }

        if (chosen == null) {
            val rejected = transport?.isAnonymous == true || init?.isAnonymous == true
            if (rejected) {
                Log.w(TAG, "Spotify returned an anonymous guest session; sp_dc cookie expired or invalid")
                return SpotifyAuthOutcome.SessionRejected
            }
            return SpotifyAuthOutcome.NetworkOrHandshakeFailed("Spotify token exchange failed.")
        }

        val token = chosen.accessToken.orEmpty()
        val expiresMs = chosen.accessTokenExpirationTimestampMs ?: (System.currentTimeMillis() + 3_600_000L)
        tokenStore.saveSpotifyPersonalToken(token, expiresMs)
        return SpotifyAuthOutcome.Connected(token, tokenStore.getSpotifyClientToken())
    }

    private suspend fun computeTotp(spDc: String): TotpPair? {
        val secret = SpotifyWebPlayer.latestSecret(okHttpClient)
            ?: readPublishedSecret()
            ?: return null
        val keyBytes = SpotifyWebPlayer.deriveSecretKeyBytes(secret)
        val serverTime = fetchServerTimeSeconds(spDc) ?: (System.currentTimeMillis() / 1_000L)
        val clientTime = System.currentTimeMillis() / 1_000L
        return TotpPair(
            otpClient = SpotifyWebPlayer.generateOtp(keyBytes, clientTime),
            otpServer = SpotifyWebPlayer.generateOtp(keyBytes, serverTime),
            version = secret.version,
        )
    }

    private fun fetchServerTimeSeconds(spDc: String): Long? =
        runCatching {
            val req = Request.Builder()
                .url(SERVER_TIME_URL)
                .header("User-Agent", SpotifyWebPlayer.CHROME_DESKTOP_USER_AGENT)
                .header("Cookie", "sp_dc=$spDc")
                .header("App-platform", "WebPlayer")
                .header("Spotify-App-Version", SPOTIFY_APP_VERSION)
                .header("Origin", SPOTIFY_ORIGIN)
                .header("Referer", "$SPOTIFY_ORIGIN/")
                .header("Accept", "application/json")
                .build()
            okHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                json.decodeFromString<SpotifyServerTimeResponse>(res.body.string()).serverTime
            }
        }.getOrNull()

    private fun readPublishedSecret(): SpotifyWebPlayer.Secret? =
        runCatching {
            val req = Request.Builder()
                .url(SECRETS_DICT_URL)
                .header("User-Agent", SpotifyWebPlayer.CHROME_DESKTOP_USER_AGENT)
                .build()
            okHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val map = json.decodeFromString<Map<String, List<Int>>>(res.body.string())
                val latestKey = map.keys.maxByOrNull { it.toIntOrNull() ?: 0 } ?: return@use null
                val cipherBytes = map[latestKey] ?: return@use null
                val version = latestKey.toIntOrNull() ?: return@use null
                val value = String(cipherBytes.map { it.toChar() }.toCharArray())
                SpotifyWebPlayer.Secret(value = value, version = version)
            }
        }.getOrNull()

    private fun requestPersonalToken(
        spDc: String,
        totp: TotpPair,
        reason: String,
    ): SpotifyPersonalTokenResponse? {
        val url =
            "$SESSION_TOKEN_URL?reason=$reason&productType=web-player" +
                "&totp=${totp.otpClient}&totpServer=${totp.otpServer}&totpVer=${totp.version}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", SpotifyWebPlayer.CHROME_DESKTOP_USER_AGENT)
            .header("Accept", "application/json")
            .header("Cookie", "sp_dc=$spDc")
            .header("App-platform", "WebPlayer")
            .header("Spotify-App-Version", SPOTIFY_APP_VERSION)
            .header("Origin", SPOTIFY_ORIGIN)
            .header("Referer", "$SPOTIFY_ORIGIN/")
            .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    Log.w(TAG, "Personal token ($reason) returned HTTP ${res.code}")
                    return@use null
                }
                json.decodeFromString<SpotifyPersonalTokenResponse>(res.body.string())
            }
        }.getOrNull()
    }

    private fun SpotifyPersonalTokenResponse?.isUsable(): Boolean {
        val token = this?.accessToken ?: return false
        return this.isAnonymous != true && token.length >= MIN_PERSONAL_TOKEN_LENGTH
    }

    private data class TotpPair(
        val otpClient: String,
        val otpServer: String,
        val version: Int,
    )

    companion object {
        private const val TAG = "SpotifyAuthRepo"
        private const val EXPIRY_GRACE_MS = 60_000L
        private const val MIN_PERSONAL_TOKEN_LENGTH = 80
        private const val REASON_TRANSPORT = "transport"
        private const val REASON_INIT = "init"

        const val SPOTIFY_ORIGIN = "https://open.spotify.com"
        const val SPOTIFY_WEB_CLIENT_ID = "d8a5ed958d274c2e8ee717e6a4b0971d"
        const val SPOTIFY_APP_VERSION = "1.2.62.476.g2ad6e7f3"

        private const val CLIENT_TOKEN_URL = "https://clienttoken.spotify.com/v1/clienttoken"
        private const val SERVER_TIME_URL = "https://open.spotify.com/api/server-time"
        private const val SESSION_TOKEN_URL = "https://open.spotify.com/api/token"
        private const val SECRETS_DICT_URL =
            "https://raw.githubusercontent.com/xyloflake/spot-secrets-go/refs/heads/main/secrets/secretDict.json"

        private const val CLIENT_TOKEN_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"

        private val SP_DC_COOKIE_REGEX = Regex("""(?:^|[;\s])sp_dc=([^;\s]+)""")

        /**
         * Extracts the `sp_dc` cookie value from either a `Cookie:` header string (`... sp_dc=AQ...;`)
         * or a raw `sp_dc` cookie value pasted directly by the user.
         */
        fun extractSpDcCookie(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isBlank()) return null
            val match = SP_DC_COOKIE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            if (match != null) {
                return match.trim('"', '\'', ';', ' ').takeIf { it.length >= 16 }
            }
            if (trimmed.contains(';')) return null
            val candidate = trimmed.trim('"', '\'', ';', ' ')
            if (candidate.contains('=') && !candidate.endsWith('=')) return null
            return candidate.takeIf { it.length >= 16 && !it.contains(' ') }
        }
    }
}
