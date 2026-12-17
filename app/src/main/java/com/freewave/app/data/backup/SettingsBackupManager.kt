package com.freewave.app.data.backup

import com.freewave.app.BuildConfig
import com.freewave.app.data.local.dao.EqPresetDao
import com.freewave.app.data.local.dao.PlaylistDao
import com.freewave.app.data.local.dao.TrackDao
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistSource
import com.freewave.app.data.local.entity.SpatialProfile
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.preferences.DefaultMusicSource
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.data.repository.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class FreeWaveBackupEnvelope(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val appVersionName: String = BuildConfig.VERSION_NAME,
    val preferences: BackupPreferencesDto,
    val customEqPresets: List<BackupEqPresetDto> = emptyList(),
    val playlists: List<BackupPlaylistDto> = emptyList(),
    val likedTracks: List<BackupTrackDto> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

@Serializable
data class BackupPreferencesDto(
    val defaultMusicSource: String = DefaultMusicSource.YTM.name,
    val streamingQuality: String = StreamingQuality.AUTO.name,
    val crossfadeMs: Int = 0,
    val skipSilence: Boolean = false,
    val replayGainEnabled: Boolean = true,
    val replayGainTargetLufs: Float = -14.0f,
    val activeEqPresetId: String = "flat",
    val amoledDark: Boolean = true,
    val dynamicColor: Boolean = true,
    val offlineOnly: Boolean = false,
    val maxStreamCacheMb: Int = 1024,
    val prewarmWifiOnly: Boolean = false,
    val autoUpdateCheckEnabled: Boolean = true,
)

@Serializable
data class BackupEqPresetDto(
    val id: String,
    val name: String,
    val preAmpDb: Float = 0f,
    val bandGainsJson: String,
    val stereoWidth: Float = 1.0f,
    val crossfeedLevel: Float = 0f,
    val compressorEnabled: Boolean = false,
    val spatialProfile: String = SpatialProfile.CUSTOM.name,
)

@Serializable
data class BackupTrackDto(
    val id: String,
    val source: String,
    val ytmVideoId: String? = null,
    val localUri: String? = null,
    val spotifyId: String? = null,
    val previewUrl: String? = null,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val loudnessDb: Float? = null,
    val isLiked: Boolean = false,
)

@Serializable
data class BackupPlaylistDto(
    val id: String,
    val name: String,
    val source: String,
    val externalId: String? = null,
    val artworkUrl: String? = null,
    val syncedAt: Long = 0L,
    val tracks: List<BackupTrackDto> = emptyList(),
)

data class BackupRestoreSummary(
    val restoredPresetsCount: Int,
    val restoredPlaylistsCount: Int,
    val restoredTracksCount: Int,
)

/**
 * Exports & restores FreeWave user preferences, custom 15-band/AutoEQ profiles, playlists,
 * and liked/saved tracks cleanly as JSON without ever writing Keystore session secrets.
 */
@Singleton
class SettingsBackupManager @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val eqPresetDao: EqPresetDao,
    private val playlistDao: PlaylistDao,
    private val trackDao: TrackDao,
    private val libraryRepository: LibraryRepository,
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val prefs = preferencesRepository.preferences.first()
        val customPresets = eqPresetDao.observeAll().first()
            .filter { !it.isBuiltIn }
            .map { preset ->
                BackupEqPresetDto(
                    id = preset.id,
                    name = preset.name,
                    preAmpDb = preset.preAmpDb,
                    bandGainsJson = preset.bandGainsJson,
                    stereoWidth = preset.stereoWidth,
                    crossfeedLevel = preset.crossfeedLevel,
                    compressorEnabled = preset.compressorEnabled,
                    spatialProfile = preset.spatialProfile.name,
                )
            }

        val playlists = playlistDao.observeAll().first().map { pl ->
            val tracks = playlistDao.getTracksInPlaylist(pl.id).map { it.toDto() }
            BackupPlaylistDto(
                id = pl.id,
                name = pl.name,
                source = pl.source.name,
                externalId = pl.externalId,
                artworkUrl = pl.artworkUrl,
                syncedAt = pl.syncedAt,
                tracks = tracks,
            )
        }

        val likedTracks = trackDao.observeLiked().first().map { it.toDto() }

        val envelope = FreeWaveBackupEnvelope(
            preferences = BackupPreferencesDto(
                defaultMusicSource = prefs.defaultMusicSource.name,
                streamingQuality = prefs.streamingQuality.name,
                crossfadeMs = prefs.crossfadeMs,
                skipSilence = prefs.skipSilence,
                replayGainEnabled = prefs.replayGainEnabled,
                replayGainTargetLufs = prefs.replayGainTargetLufs,
                activeEqPresetId = prefs.activeEqPresetId,
                amoledDark = prefs.amoledDark,
                dynamicColor = prefs.dynamicColor,
                offlineOnly = prefs.offlineOnly,
                maxStreamCacheMb = prefs.maxStreamCacheMb,
                prewarmWifiOnly = prefs.prewarmWifiOnly,
                autoUpdateCheckEnabled = prefs.autoUpdateCheckEnabled,
            ),
            customEqPresets = customPresets,
            playlists = playlists,
            likedTracks = likedTracks,
        )
        json.encodeToString(envelope)
    }

    suspend fun importBackupJson(rawJson: String): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val envelope = json.decodeFromString<FreeWaveBackupEnvelope>(rawJson)
            require(envelope.schemaVersion in 1..FreeWaveBackupEnvelope.CURRENT_SCHEMA_VERSION) {
                "Unsupported backup version ${envelope.schemaVersion}"
            }

            val prefsDto = envelope.preferences
            runCatching { DefaultMusicSource.valueOf(prefsDto.defaultMusicSource) }.getOrNull()?.let {
                preferencesRepository.setDefaultMusicSource(it)
            }
            runCatching { StreamingQuality.valueOf(prefsDto.streamingQuality) }.getOrNull()?.let {
                preferencesRepository.setStreamingQuality(it)
            }
            preferencesRepository.setCrossfadeMs(prefsDto.crossfadeMs)
            preferencesRepository.setSkipSilence(prefsDto.skipSilence)
            preferencesRepository.setReplayGain(prefsDto.replayGainEnabled, prefsDto.replayGainTargetLufs)
            preferencesRepository.setAmoledDark(prefsDto.amoledDark)
            preferencesRepository.setDynamicColor(prefsDto.dynamicColor)
            preferencesRepository.setOfflineOnly(prefsDto.offlineOnly)
            preferencesRepository.setMaxStreamCacheMb(prefsDto.maxStreamCacheMb)
            preferencesRepository.setPrewarmWifiOnly(prefsDto.prewarmWifiOnly)
            preferencesRepository.setAutoUpdateCheckEnabled(prefsDto.autoUpdateCheckEnabled)

            val restoredPresets = envelope.customEqPresets.map { dto ->
                EqPresetEntity(
                    id = dto.id,
                    name = dto.name,
                    isBuiltIn = false,
                    preAmpDb = dto.preAmpDb,
                    bandGainsJson = dto.bandGainsJson,
                    stereoWidth = dto.stereoWidth,
                    crossfeedLevel = dto.crossfeedLevel,
                    compressorEnabled = dto.compressorEnabled,
                    spatialProfile = runCatching { SpatialProfile.valueOf(dto.spatialProfile) }
                        .getOrDefault(SpatialProfile.CUSTOM),
                )
            }
            if (restoredPresets.isNotEmpty()) {
                eqPresetDao.upsertAll(restoredPresets)
            }
            preferencesRepository.setActiveEqPresetId(prefsDto.activeEqPresetId)

            var trackCount = 0
            if (envelope.likedTracks.isNotEmpty()) {
                val likedEntities = envelope.likedTracks.map { it.toEntity() }
                libraryRepository.upsertTracks(likedEntities)
                trackCount += likedEntities.size
            }

            for (plDto in envelope.playlists) {
                val playlist = PlaylistEntity(
                    id = plDto.id,
                    name = plDto.name,
                    source = runCatching { PlaylistSource.valueOf(plDto.source) }
                        .getOrDefault(PlaylistSource.LOCAL),
                    externalId = plDto.externalId,
                    artworkUrl = plDto.artworkUrl,
                    syncedAt = plDto.syncedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                )
                libraryRepository.upsertPlaylist(playlist)
                val trackEntities = plDto.tracks.map { it.toEntity() }
                if (trackEntities.isNotEmpty()) {
                    libraryRepository.replacePlaylistTracks(plDto.id, trackEntities)
                    trackCount += trackEntities.size
                }
            }

            BackupRestoreSummary(
                restoredPresetsCount = restoredPresets.size,
                restoredPlaylistsCount = envelope.playlists.size,
                restoredTracksCount = trackCount,
            )
        }
    }

    private fun TrackEntity.toDto(): BackupTrackDto = BackupTrackDto(
        id = id,
        source = source.name,
        ytmVideoId = ytmVideoId,
        localUri = localUri,
        spotifyId = spotifyId,
        previewUrl = previewUrl,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        artworkUrl = artworkUrl,
        loudnessDb = loudnessDb,
        isLiked = isLiked,
    )

    private fun BackupTrackDto.toEntity(): TrackEntity = TrackEntity(
        id = id,
        source = runCatching { TrackSource.valueOf(source) }.getOrDefault(TrackSource.YTM),
        ytmVideoId = ytmVideoId,
        localUri = localUri,
        spotifyId = spotifyId,
        previewUrl = previewUrl,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        artworkUrl = artworkUrl,
        loudnessDb = loudnessDb,
        isLiked = isLiked,
    )
}
