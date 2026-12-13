package com.freewave.app.ui.playback

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.repository.LibraryRepository
import com.freewave.app.playback.LocalAudioMetadataReader
import com.freewave.app.playback.PlaybackController
import com.freewave.app.playback.PlaybackTrack
import com.freewave.app.playback.PlaybackUiState
import com.freewave.app.playback.SleepTimerController
import com.freewave.app.playback.cache.CacheHolder
import com.freewave.app.playback.toPlaybackTrack
import dagger.hilt.android.lifecycle.HiltViewModel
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
    private val playbackController: PlaybackController,
    private val sleepTimerController: SleepTimerController,
    private val libraryRepository: LibraryRepository,
    private val localAudioMetadataReader: LocalAudioMetadataReader,
    private val cacheHolder: CacheHolder,
) : ViewModel() {

    val playbackState: StateFlow<PlaybackUiState> = playbackController.state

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
}
