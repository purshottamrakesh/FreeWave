package com.freewave.app.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.freewave.app.data.local.BuiltInEqPresets
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

enum class StreamingQuality {
    AUTO,
    HIGH,
    LOW,
}

enum class DefaultMusicSource {
    YTM,
    SPOTIFY,
}

fun resolveEffectiveMusicSource(
    preferred: DefaultMusicSource,
    spotifyConnected: Boolean,
): DefaultMusicSource =
    if (preferred == DefaultMusicSource.SPOTIFY && spotifyConnected) {
        DefaultMusicSource.SPOTIFY
    } else {
        DefaultMusicSource.YTM
    }

data class UserPreferences(
    val defaultMusicSource: DefaultMusicSource = DefaultMusicSource.YTM,
    val streamingQuality: StreamingQuality = StreamingQuality.AUTO,
    val crossfadeMs: Int = 0,
    val skipSilence: Boolean = false,
    val replayGainEnabled: Boolean = true,
    val replayGainTargetLufs: Float = -14.0f,
    val activeEqPresetId: String = BuiltInEqPresets.FLAT_ID,
    val amoledDark: Boolean = true,
    val dynamicColor: Boolean = true,
    val offlineOnly: Boolean = false,
    val maxStreamCacheMb: Int = 1024,
    val prewarmWifiOnly: Boolean = false,
    val permissionsOnboardingDismissed: Boolean = false,
    val lastUpdateCheckAtMs: Long = 0L,
    val autoUpdateCheckEnabled: Boolean = true,
)

@Singleton
class PreferencesRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private object Keys {
        val DEFAULT_MUSIC_SOURCE = stringPreferencesKey("default_music_source")
        val STREAMING_QUALITY = stringPreferencesKey("streaming_quality")
        val CROSSFADE_MS = intPreferencesKey("crossfade_ms")
        val SKIP_SILENCE = booleanPreferencesKey("skip_silence")
        val REPLAY_GAIN_ENABLED = booleanPreferencesKey("replay_gain_enabled")
        val REPLAY_GAIN_TARGET_LUFS = floatPreferencesKey("replay_gain_target_lufs")
        val ACTIVE_EQ_PRESET_ID = stringPreferencesKey("active_eq_preset_id")
        val AMOLED_DARK = booleanPreferencesKey("amoled_dark")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val OFFLINE_ONLY = booleanPreferencesKey("offline_only")
        val MAX_STREAM_CACHE_MB = intPreferencesKey("max_stream_cache_mb")
        val PREWARM_WIFI_ONLY = booleanPreferencesKey("prewarm_wifi_only")
        val PERMISSIONS_ONBOARDING_DISMISSED = booleanPreferencesKey("permissions_onboarding_dismissed")
        val LAST_UPDATE_CHECK_AT_MS = androidx.datastore.preferences.core.longPreferencesKey("last_update_check_at_ms")
        val AUTO_UPDATE_CHECK_ENABLED = booleanPreferencesKey("auto_update_check_enabled")
    }

    val preferences: Flow<UserPreferences> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs ->
            val quality = prefs[Keys.STREAMING_QUALITY]?.let { raw ->
                runCatching { StreamingQuality.valueOf(raw) }.getOrNull()
            } ?: StreamingQuality.AUTO

            val source = prefs[Keys.DEFAULT_MUSIC_SOURCE]?.let { raw ->
                runCatching { DefaultMusicSource.valueOf(raw) }.getOrNull()
            } ?: DefaultMusicSource.YTM

            UserPreferences(
                defaultMusicSource = source,
                streamingQuality = quality,
                crossfadeMs = (prefs[Keys.CROSSFADE_MS] ?: 0).coerceIn(0, 12_000),
                skipSilence = prefs[Keys.SKIP_SILENCE] ?: false,
                replayGainEnabled = prefs[Keys.REPLAY_GAIN_ENABLED] ?: true,
                replayGainTargetLufs = (prefs[Keys.REPLAY_GAIN_TARGET_LUFS] ?: -14.0f).coerceIn(-24.0f, -6.0f),
                activeEqPresetId = prefs[Keys.ACTIVE_EQ_PRESET_ID] ?: BuiltInEqPresets.FLAT_ID,
                amoledDark = prefs[Keys.AMOLED_DARK] ?: true,
                dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
                offlineOnly = prefs[Keys.OFFLINE_ONLY] ?: false,
                maxStreamCacheMb = (prefs[Keys.MAX_STREAM_CACHE_MB] ?: 1024).coerceIn(128, 8192),
                prewarmWifiOnly = prefs[Keys.PREWARM_WIFI_ONLY] ?: false,
                permissionsOnboardingDismissed = prefs[Keys.PERMISSIONS_ONBOARDING_DISMISSED] ?: false,
                lastUpdateCheckAtMs = prefs[Keys.LAST_UPDATE_CHECK_AT_MS] ?: 0L,
                autoUpdateCheckEnabled = prefs[Keys.AUTO_UPDATE_CHECK_ENABLED] ?: true,
            )
        }

    suspend fun setDefaultMusicSource(source: DefaultMusicSource) {
        dataStore.edit { it[Keys.DEFAULT_MUSIC_SOURCE] = source.name }
    }

    suspend fun setStreamingQuality(quality: StreamingQuality) {
        dataStore.edit { it[Keys.STREAMING_QUALITY] = quality.name }
    }

    suspend fun setCrossfadeMs(crossfadeMs: Int) {
        dataStore.edit { it[Keys.CROSSFADE_MS] = crossfadeMs.coerceIn(0, 12_000) }
    }

    suspend fun setSkipSilence(enabled: Boolean) {
        dataStore.edit { it[Keys.SKIP_SILENCE] = enabled }
    }

    suspend fun setReplayGain(enabled: Boolean, targetLufs: Float = -14.0f) {
        dataStore.edit {
            it[Keys.REPLAY_GAIN_ENABLED] = enabled
            it[Keys.REPLAY_GAIN_TARGET_LUFS] = targetLufs.coerceIn(-24.0f, -6.0f)
        }
    }

    suspend fun setActiveEqPresetId(presetId: String) {
        dataStore.edit { it[Keys.ACTIVE_EQ_PRESET_ID] = presetId }
    }

    suspend fun setAmoledDark(enabled: Boolean) {
        dataStore.edit { it[Keys.AMOLED_DARK] = enabled }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setOfflineOnly(enabled: Boolean) {
        dataStore.edit { it[Keys.OFFLINE_ONLY] = enabled }
    }

    suspend fun setMaxStreamCacheMb(maxMb: Int) {
        dataStore.edit { it[Keys.MAX_STREAM_CACHE_MB] = maxMb.coerceIn(128, 8192) }
    }

    suspend fun setPrewarmWifiOnly(enabled: Boolean) {
        dataStore.edit { it[Keys.PREWARM_WIFI_ONLY] = enabled }
    }

    suspend fun setPermissionsOnboardingDismissed(dismissed: Boolean) {
        dataStore.edit { it[Keys.PERMISSIONS_ONBOARDING_DISMISSED] = dismissed }
    }

    suspend fun setLastUpdateCheckAtMs(timestampMs: Long) {
        dataStore.edit { it[Keys.LAST_UPDATE_CHECK_AT_MS] = timestampMs }
    }

    suspend fun setAutoUpdateCheckEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_UPDATE_CHECK_ENABLED] = enabled }
    }
}
