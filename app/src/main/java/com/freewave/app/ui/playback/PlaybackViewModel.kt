package com.freewave.app.ui.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.freewave.app.data.backup.SettingsBackupManager
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.preferences.DefaultMusicSource
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.data.repository.LibraryRepository
import com.freewave.app.playback.LocalAudioMetadataReader
import com.freewave.app.playback.PlaybackController
import com.freewave.app.playback.PlaybackTrack
import com.freewave.app.playback.PlaybackUiState
import com.freewave.app.playback.SleepTimerController
import com.freewave.app.playback.cache.CacheHolder
import com.freewave.app.playback.dsp.AudioDspController
import com.freewave.app.playback.dsp.AudioDspUiState
import com.freewave.app.playback.dsp.AudioSpectrumSnapshot
import com.freewave.app.playback.toPlaybackTrack
import com.freewave.app.update.ApkInstallLaunchResult
import com.freewave.app.update.AppUpdateManager
import com.freewave.app.update.AppUpdateUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CacheStats(
    val streamCacheBytes: Long = 0L,
    val downloadCacheBytes: Long = 0L,
)

@HiltViewModel
class PlaybackViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val playbackController: PlaybackController,
    private val sleepTimerController: SleepTimerController,
    private val libraryRepository: LibraryRepository,
    private val localAudioMetadataReader: LocalAudioMetadataReader,
    private val cacheHolder: CacheHolder,
    private val audioDspController: AudioDspController,
    private val preferencesRepository: PreferencesRepository,
    private val appUpdateManager: AppUpdateManager,
    private val settingsBackupManager: SettingsBackupManager,
) : ViewModel() {

    val playbackState: StateFlow<PlaybackUiState> = playbackController.state
    val dspState: StateFlow<AudioDspUiState> = audioDspController.uiState
    val spectrumState: StateFlow<AudioSpectrumSnapshot> = audioDspController.spectrum
    val updateState: StateFlow<AppUpdateUiState> = appUpdateManager.uiState

    private val _backupStatusMessage = MutableStateFlow<String?>(null)
    val backupStatusMessage: StateFlow<String?> = _backupStatusMessage.asStateFlow()

    private val _pendingInstallPermissionIntent = MutableStateFlow<Intent?>(null)
    val pendingInstallPermissionIntent: StateFlow<Intent?> = _pendingInstallPermissionIntent.asStateFlow()

    val localTracks: StateFlow<List<TrackEntity>> = libraryRepository
        .observeTracksBySource(TrackSource.LOCAL)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _cacheStats = MutableStateFlow(CacheStats())
    val cacheStats: StateFlow<CacheStats> = _cacheStats.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { playbackController.ensureConnected() }
        }
        viewModelScope.launch {
            val tracks = localTracks.first { it.isNotEmpty() }
            val updated = localAudioMetadataReader.backfillMissingArtwork(tracks)
            if (updated.isNotEmpty()) {
                libraryRepository.upsertTracks(updated)
            }
        }
        refreshCacheStats()
    }

    fun importAndPlayLocalFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val entities = localAudioMetadataReader.readTracks(uris)
            if (entities.isEmpty()) return@launch
            libraryRepository.upsertTracks(entities)
            playbackController.playTracks(entities.map { it.toPlaybackTrack() }, startIndex = 0)
        }
    }

    fun playLocalLibrary(startIndex: Int) {
        val tracks = localTracks.value.map { it.toPlaybackTrack() }
        playbackController.playTracks(tracks, startIndex)
    }

    fun playNext(track: TrackEntity) {
        playbackController.playNext(track.toPlaybackTrack())
    }

    fun addToQueue(track: TrackEntity) {
        playbackController.addToQueue(track.toPlaybackTrack())
    }

    fun playTrack(track: PlaybackTrack) {
        playbackController.playTrack(track)
    }

    fun togglePlayPause() = playbackController.togglePlayPause()

    fun skipToNext() = playbackController.skipToNext()

    fun skipToPrevious() = playbackController.skipToPrevious()

    fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)

    fun toggleShuffle() = playbackController.toggleShuffle()

    fun cycleRepeatMode() = playbackController.cycleRepeatMode()

    fun skipToQueueIndex(index: Int) = playbackController.skipToIndex(index)

    fun removeFromQueue(index: Int) = playbackController.removeFromQueue(index)

    fun startSleepTimer(minutes: Int) = sleepTimerController.startMinutes(minutes)

    fun startCustomSleepTimer(durationMs: Long) = sleepTimerController.startDurationMs(durationMs)

    fun cancelSleepTimer() = sleepTimerController.cancel()

    fun selectEqPreset(presetId: String) = audioDspController.selectPreset(presetId)

    fun updateEqBand(bandIndex: Int, gainDb: Float) = audioDspController.updateDraftBand(bandIndex, gainDb)

    fun updatePreAmp(preAmpDb: Float) = audioDspController.updateDraftPreAmp(preAmpDb)

    fun updateSpatialParams(width: Float, crossfeed: Float) =
        audioDspController.updateDraftSpatial(width, crossfeed)

    fun commitEqChanges() = audioDspController.commitDraftChanges()

    fun setCompressorEnabled(enabled: Boolean) = audioDspController.setCompressorEnabled(enabled)

    fun saveEqPresetAs(name: String) = audioDspController.savePresetAs(name)

    fun deleteCustomEqPreset(presetId: String) = audioDspController.deleteCustomPreset(presetId)

    fun resetEqToFlat() = audioDspController.resetActiveToFlat()

    fun clearDspBanner() = audioDspController.clearBanner()

    fun setSkipSilence(enabled: Boolean) = audioDspController.setSkipSilence(enabled)

    fun setCrossfadeMs(crossfadeMs: Int) = audioDspController.setCrossfadeMs(crossfadeMs)

    fun setReplayGain(enabled: Boolean, targetLufs: Float) = audioDspController.setReplayGain(enabled, targetLufs)

    fun setStreamingQuality(quality: StreamingQuality) {
        viewModelScope.launch {
            preferencesRepository.setStreamingQuality(quality)
        }
    }

    fun setDefaultMusicSource(source: DefaultMusicSource) {
        viewModelScope.launch {
            preferencesRepository.setDefaultMusicSource(source)
        }
    }

    fun setOfflineOnly(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setOfflineOnly(enabled)
        }
    }

    fun setPrewarmWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPrewarmWifiOnly(enabled)
        }
    }

    fun setPermissionsOnboardingDismissed(dismissed: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPermissionsOnboardingDismissed(dismissed)
        }
    }

    fun importAutoEqUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val fileName = resolveFileName(uri) ?: "AutoEQ Profile"
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (text.isNullOrBlank()) {
                audioDspController.importAutoEqContent(fileName, "")
            } else {
                audioDspController.importAutoEqContent(fileName, text)
            }
        }
    }

    private fun resolveFileName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        } ?: uri.lastPathSegment
    }.getOrNull()

    fun refreshCacheStats() {
        viewModelScope.launch(Dispatchers.IO) {
            _cacheStats.value = CacheStats(
                streamCacheBytes = cacheHolder.streamCacheBytes(),
                downloadCacheBytes = cacheHolder.downloadCacheBytes(),
            )
        }
    }

    fun clearStreamCache() {
        viewModelScope.launch(Dispatchers.IO) {
            cacheHolder.clearStreamCache()
            refreshCacheStats()
        }
    }

    fun checkForUpdates(force: Boolean = true) {
        viewModelScope.launch {
            appUpdateManager.checkForUpdates(force = force)
        }
    }

    fun startOrResumeUpdateDownload() {
        appUpdateManager.startOrResumeDownload()
    }

    fun pauseUpdateDownload() {
        appUpdateManager.pauseOrCancelDownload()
    }

    fun installDownloadedUpdate() {
        viewModelScope.launch {
            when (val res = appUpdateManager.launchInstall()) {
                is ApkInstallLaunchResult.RequiresInstallPermission ->
                    _pendingInstallPermissionIntent.value = res.settingsIntent
                else -> Unit
            }
        }
    }

    fun consumePendingInstallPermissionIntent() {
        _pendingInstallPermissionIntent.value = null
    }

    fun setAutoUpdateCheckEnabled(enabled: Boolean) {
        appUpdateManager.setAutoCheckEnabled(enabled)
    }

    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val json = settingsBackupManager.exportBackupJson()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: error("Unable to open backup destination")
            }.onSuccess {
                _backupStatusMessage.value = "Exported settings, EQ presets & playlists backup cleanly."
            }.onFailure { err ->
                _backupStatusMessage.value = "Backup export failed: ${err.message}"
            }
        }
    }

    fun importBackupFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Unable to read backup file")
                settingsBackupManager.importBackupJson(text).getOrThrow()
            }.onSuccess { summary ->
                _backupStatusMessage.value =
                    "Restored ${summary.restoredPlaylistsCount} playlist(s), ${summary.restoredPresetsCount} custom EQ preset(s), and settings."
            }.onFailure { err ->
                _backupStatusMessage.value = "Restore failed: ${err.message}"
            }
        }
    }

    fun clearBackupStatus() {
        _backupStatusMessage.value = null
    }
}
