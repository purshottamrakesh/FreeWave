package com.freewave.app.data.remote.spotify

import android.util.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Inspects Spotify's live Web Player HTML/JS bundles to extract current:
 * 1. TOTP secrets & versions (so session token handshakes never go stale on bundle rebuilds).
 * 2. Persisted GraphQL query hashes (`"<op>","query","<64-hex>"`).
 */
object SpotifyWebPlayer {

    private const val TAG = "SpotifyWebPlayer"
    private const val PLAYER_PAGE = "https://open.spotify.com/"
    private const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L
    private const val MAX_SCRIPTS = 4

    const val CHROME_DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"

    const val CANVAS_OPERATION = "canvas"
    const val SEARCH_OPERATION = "assistedCurationSearch"

    @Volatile
    private var cachedScript: String? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    private val scriptMutex = Mutex()

    private val WEB_PLAYER_SCRIPT_REGEX =
        Regex("""https://open\.spotifycdn\.com/cdn/build/web-player/[A-Za-z0-9._~-]+\.(?:js|mjs)""")

    private val OPERATION_DECLARATION_REGEX =
        Regex("""["'](\w+)["']\s*,\s*["']query["']\s*,\s*["']([0-9a-f]{64})["']""")

    private val SECRET_ENTRY_REGEX =
        Regex("""secret:\s*(?:'((?:[^'\\]|\\.)*)'|"((?:[^"\\]|\\.)*)")\s*,\s*version:\s*(\d+)""")

    data class Secret(
        val value: String,
        val version: Int,
    )

    suspend fun getPlayerScript(
        okHttpClient: OkHttpClient,
        forceRefresh: Boolean = false,
    ): String? {
        val current = cachedScript
        val age = System.currentTimeMillis() - cachedAtMs
        if (!forceRefresh && current != null && cachedAtMs != 0L && age < CACHE_TTL_MS) {
            return current
        }
        return scriptMutex.withLock {
            val again = cachedScript
            val againAge = System.currentTimeMillis() - cachedAtMs
            if (!forceRefresh && again != null && cachedAtMs != 0L && againAge < CACHE_TTL_MS) {
                return@withLock again
            }
            val fetched = fetchPlayerBundle(okHttpClient)
            cachedAtMs = System.currentTimeMillis()
            cachedScript = fetched
            fetched
        }
    }

    suspend fun latestSecret(
        okHttpClient: OkHttpClient,
        forceRefresh: Boolean = false,
    ): Secret? {
        val body = getPlayerScript(okHttpClient, forceRefresh = forceRefresh) ?: return null
        return parseSecrets(body).firstOrNull()
    }

    suspend fun queryHash(
        okHttpClient: OkHttpClient,
        operation: String,
    ): String? {
        val body = getPlayerScript(okHttpClient) ?: return null
        return parseQueryHash(body, operation)
    }

    fun parseScripts(html: String): List<String> =
        WEB_PLAYER_SCRIPT_REGEX.findAll(html).map { it.value }.distinct().toList()

    fun parseQueryHash(script: String, operation: String): String? =
        OPERATION_DECLARATION_REGEX.findAll(script)
            .firstOrNull { it.groupValues[1] == operation }
            ?.groupValues
            ?.get(2)

    fun parseSecrets(script: String): List<Secret> {
        return SECRET_ENTRY_REGEX.findAll(script)
            .mapNotNull { match ->
                val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }
                val version = match.groupValues[3].toIntOrNull() ?: return@mapNotNull null
                if (raw.isEmpty()) return@mapNotNull null
                Secret(unescapeJsString(raw), version)
            }
            .sortedByDescending { it.version }
            .toList()
    }

    /**
     * Derives the ASCII decimal key bytes from Spotify's obfuscated cipher string (`byte xor ((i % 33) + 9)`).
     */
    fun deriveSecretKeyBytes(cipherChars: List<Int>): ByteArray {
        val keyString = buildString(cipherChars.size * 2) {
            cipherChars.forEachIndexed { index, byteVal ->
                val decoded = byteVal xor ((index % 33) + 9)
                append(decoded)
            }
        }
        return keyString.toByteArray(Charsets.US_ASCII)
    }

    fun deriveSecretKeyBytes(secret: Secret): ByteArray =
        deriveSecretKeyBytes(secret.value.map { it.code })

    fun generateOtp(secretKeyBytes: ByteArray, timestampSeconds: Long): String {
        val counter = timestampSeconds / 30L
        val counterBytes = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(counter).array()
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secretKeyBytes, "HmacSHA1"))
        val digest = mac.doFinal(counterBytes)
        val offset = digest[digest.size - 1].toInt() and 0x0F
        val binary =
            ((digest[offset].toInt() and 0x7F) shl 24) or
                ((digest[offset + 1].toInt() and 0xFF) shl 16) or
                ((digest[offset + 2].toInt() and 0xFF) shl 8) or
                (digest[offset + 3].toInt() and 0xFF)
        return (binary % 1_000_000).toString().padStart(6, '0')
    }

    private fun fetchPlayerBundle(okHttpClient: OkHttpClient): String? {
        val html = fetchText(okHttpClient, PLAYER_PAGE) ?: return null
        val bundles = parseScripts(html)
        for (bundleUrl in bundles.take(MAX_SCRIPTS)) {
            val body = fetchText(okHttpClient, bundleUrl) ?: continue
            if (parseQueryHash(body, CANVAS_OPERATION) != null || parseSecrets(body).isNotEmpty()) {
                return body
            }
        }
        Log.w(TAG, "No web-player JS bundle contained TOTP secrets or query hashes")
        return null
    }

    private fun fetchText(okHttpClient: OkHttpClient, url: String): String? =
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", CHROME_DESKTOP_USER_AGENT)
                .header("Referer", PLAYER_PAGE)
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body.string() else null
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed fetching Spotify web-player asset: ${err.message}")
        }.getOrNull()

    internal fun clearCacheForTest() {
        cachedScript = null
        cachedAtMs = 0L
    }

    private fun unescapeJsString(raw: String): String {
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                val next = raw[i + 1]
                out.append(
                    when (next) {
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        else -> next
                    },
                )
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
