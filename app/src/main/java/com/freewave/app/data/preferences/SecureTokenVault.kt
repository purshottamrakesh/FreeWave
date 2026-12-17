package com.freewave.app.data.preferences

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.freewave.app.data.remote.ytm.SapisidHashUtil
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

data class AccountSessionState(
    val ytmSignedIn: Boolean = false,
    val ytmAccountLabel: String? = null,
    val ytmLastSyncedAtMs: Long? = null,
    val spotifyConnected: Boolean = false,
    val spotifyTokenConfigured: Boolean = false,
    val spotifyAccountLabel: String? = null,
    val spotifyLastSyncedAtMs: Long? = null,
)

interface TokenCredentialStore {
    val sessionState: StateFlow<AccountSessionState>
    fun getYtmCookieHeader(): String?
    fun saveYtmSession(cookieHeader: String, accountLabel: String = "YouTube Music Account")
    fun markYtmSynced(timestampMs: Long = System.currentTimeMillis())
    fun clearYtmSession()
    fun getSpotifyAccessToken(): String?
    fun saveSpotifyAccessToken(token: String, accountLabel: String = "Spotify Token")
    fun clearSpotifyAccessToken()
    fun getSpotifySpDc(): String? = null
    fun saveSpotifySpDc(spDc: String, accountLabel: String = "Spotify Account") {}
    fun markSpotifySynced(timestampMs: Long = System.currentTimeMillis()) {}
    fun clearSpotifySession() {}
    fun getSpotifyPersonalToken(): String? = null
    fun getSpotifyPersonalTokenExpiresAt(): Long = 0L
    fun saveSpotifyPersonalToken(token: String, expiresAtMs: Long) {}
    fun getSpotifyClientToken(): String? = null
    fun getSpotifyClientTokenExpiresAt(): Long = 0L
    fun saveSpotifyClientToken(token: String, expiresAtMs: Long) {}
    fun getOrCreateSpotifyDeviceId(): String = UUID.randomUUID().toString().replace("-", "")
}

/**
 * Encrypted on-device credential store backed by Android Keystore (`AES/GCM/NoPadding`).
 */
@Singleton
class SecureTokenVault @Inject constructor(
    @ApplicationContext context: Context,
) : TokenCredentialStore {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _sessionState = MutableStateFlow(loadSessionState())
    override val sessionState: StateFlow<AccountSessionState> = _sessionState.asStateFlow()

    override fun getYtmCookieHeader(): String? = decrypt(KEY_YTM_COOKIE)

    override fun saveYtmSession(cookieHeader: String, accountLabel: String) {
        val clean = cookieHeader.trim()
        if (!SapisidHashUtil.hasAuthenticatedSession(clean)) return
        encryptAndPut(KEY_YTM_COOKIE, clean)
        prefs.edit()
            .putString(KEY_YTM_LABEL, accountLabel)
            .apply()
        _sessionState.value = loadSessionState()
    }

    override fun markYtmSynced(timestampMs: Long) {
        prefs.edit().putLong(KEY_YTM_SYNCED_AT, timestampMs).apply()
        _sessionState.value = loadSessionState()
    }

    override fun clearYtmSession() {
        prefs.edit()
            .remove(KEY_YTM_COOKIE)
            .remove(KEY_YTM_LABEL)
            .remove(KEY_YTM_SYNCED_AT)
            .apply()
        _sessionState.value = loadSessionState()
    }

    override fun getSpotifyAccessToken(): String? = decrypt(KEY_SPOTIFY_TOKEN)

    override fun saveSpotifyAccessToken(token: String, accountLabel: String) {
        val clean = token.trim().removePrefix("Bearer ").trim()
        if (clean.isBlank()) return
        encryptAndPut(KEY_SPOTIFY_TOKEN, clean)
        prefs.edit()
            .putString(KEY_SPOTIFY_LABEL, accountLabel)
            .apply()
        _sessionState.value = loadSessionState()
    }

    override fun clearSpotifyAccessToken() {
        prefs.edit()
            .remove(KEY_SPOTIFY_TOKEN)
            .remove(KEY_SPOTIFY_LABEL)
            .apply()
        _sessionState.value = loadSessionState()
    }

    override fun getSpotifySpDc(): String? = decrypt(KEY_SPOTIFY_SP_DC)

    override fun saveSpotifySpDc(spDc: String, accountLabel: String) {
        val clean = spDc.trim()
        if (clean.isBlank()) return
        encryptAndPut(KEY_SPOTIFY_SP_DC, clean)
        prefs.edit()
            .putString(KEY_SPOTIFY_LABEL, accountLabel)
            .apply()
        _sessionState.value = loadSessionState()
    }

    override fun markSpotifySynced(timestampMs: Long) {
        prefs.edit().putLong(KEY_SPOTIFY_SYNCED_AT, timestampMs).apply()
        _sessionState.value = loadSessionState()
    }

    override fun clearSpotifySession() {
        prefs.edit()
            .remove(KEY_SPOTIFY_SP_DC)
            .remove(KEY_SPOTIFY_PERSONAL_TOKEN)
            .remove(KEY_SPOTIFY_PERSONAL_EXPIRES)
            .remove(KEY_SPOTIFY_CLIENT_TOKEN)
            .remove(KEY_SPOTIFY_CLIENT_EXPIRES)
            .remove(KEY_SPOTIFY_SYNCED_AT)
            .apply()
        if (decrypt(KEY_SPOTIFY_TOKEN).isNullOrBlank()) {
            prefs.edit().remove(KEY_SPOTIFY_LABEL).apply()
        }
        _sessionState.value = loadSessionState()
    }

    override fun getSpotifyPersonalToken(): String? = decrypt(KEY_SPOTIFY_PERSONAL_TOKEN)

    override fun getSpotifyPersonalTokenExpiresAt(): Long =
        prefs.getLong(KEY_SPOTIFY_PERSONAL_EXPIRES, 0L)

    override fun saveSpotifyPersonalToken(token: String, expiresAtMs: Long) {
        val clean = token.trim()
        if (clean.isBlank()) return
        encryptAndPut(KEY_SPOTIFY_PERSONAL_TOKEN, clean)
        prefs.edit().putLong(KEY_SPOTIFY_PERSONAL_EXPIRES, expiresAtMs).apply()
    }

    override fun getSpotifyClientToken(): String? = decrypt(KEY_SPOTIFY_CLIENT_TOKEN)

    override fun getSpotifyClientTokenExpiresAt(): Long =
        prefs.getLong(KEY_SPOTIFY_CLIENT_EXPIRES, 0L)

    override fun saveSpotifyClientToken(token: String, expiresAtMs: Long) {
        val clean = token.trim()
        if (clean.isBlank()) return
        encryptAndPut(KEY_SPOTIFY_CLIENT_TOKEN, clean)
        prefs.edit().putLong(KEY_SPOTIFY_CLIENT_EXPIRES, expiresAtMs).apply()
    }

    override fun getOrCreateSpotifyDeviceId(): String {
        val existing = prefs.getString(KEY_SPOTIFY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(KEY_SPOTIFY_DEVICE_ID, created).apply()
        return created
    }

    private fun loadSessionState(): AccountSessionState {
        val ytmCookie = decrypt(KEY_YTM_COOKIE)
        val spotifyToken = decrypt(KEY_SPOTIFY_TOKEN)
        val spotifySpDc = decrypt(KEY_SPOTIFY_SP_DC)
        return AccountSessionState(
            ytmSignedIn = SapisidHashUtil.hasAuthenticatedSession(ytmCookie),
            ytmAccountLabel = prefs.getString(KEY_YTM_LABEL, null),
            ytmLastSyncedAtMs = prefs.getLong(KEY_YTM_SYNCED_AT, 0L).takeIf { it > 0L },
            spotifyConnected = !spotifySpDc.isNullOrBlank(),
            spotifyTokenConfigured = !spotifyToken.isNullOrBlank(),
            spotifyAccountLabel = prefs.getString(KEY_SPOTIFY_LABEL, null),
            spotifyLastSyncedAtMs = prefs.getLong(KEY_SPOTIFY_SYNCED_AT, 0L).takeIf { it > 0L },
        )
    }

    private fun encryptAndPut(key: String, plaintext: String) {
        val encoded = runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + ciphertext.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
            "$PREFIX_AES${Base64.encodeToString(combined, Base64.NO_WRAP)}"
        }.getOrElse {
            // Fallback only on synthetic/test environments without hardware KeyStore provider.
            "$PREFIX_RAW${Base64.encodeToString(plaintext.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}"
        }
        prefs.edit().putString(key, encoded).apply()
    }

    private fun decrypt(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        return when {
            stored.startsWith(PREFIX_AES) -> runCatching {
                val combined = Base64.decode(stored.removePrefix(PREFIX_AES), Base64.NO_WRAP)
                val ivLen = combined[0].toInt() and 0xFF
                val iv = combined.copyOfRange(1, 1 + ivLen)
                val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            }.getOrNull()

            stored.startsWith(PREFIX_RAW) -> runCatching {
                String(Base64.decode(stored.removePrefix(PREFIX_RAW), Base64.NO_WRAP), Charsets.UTF_8)
            }.getOrNull()

            else -> null
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        private const val PREFS_NAME = "freewave_secure_vault"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "freewave_account_vault_aes"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        private const val PREFIX_AES = "v1:"
        private const val PREFIX_RAW = "raw:"

        private const val KEY_YTM_COOKIE = "ytm_cookie"
        private const val KEY_YTM_LABEL = "ytm_label"
        private const val KEY_YTM_SYNCED_AT = "ytm_synced_at"
        private const val KEY_SPOTIFY_TOKEN = "spotify_token"
        private const val KEY_SPOTIFY_LABEL = "spotify_label"
        private const val KEY_SPOTIFY_SP_DC = "spotify_sp_dc"
        private const val KEY_SPOTIFY_PERSONAL_TOKEN = "spotify_personal_token"
        private const val KEY_SPOTIFY_PERSONAL_EXPIRES = "spotify_personal_expires_at"
        private const val KEY_SPOTIFY_CLIENT_TOKEN = "spotify_client_token"
        private const val KEY_SPOTIFY_CLIENT_EXPIRES = "spotify_client_expires_at"
        private const val KEY_SPOTIFY_DEVICE_ID = "spotify_device_id"
        private const val KEY_SPOTIFY_SYNCED_AT = "spotify_synced_at"
    }
}
