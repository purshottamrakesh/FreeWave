package com.freewave.app.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.freewave.app.playback.service.FreeWavePlaybackService
import com.freewave.app.playback.source.QueuePreWarmer
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class RepeatMode {
    OFF,
    ALL,
    ONE,
    ;

    fun next(): RepeatMode = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }

    fun toPlayerRepeatMode(): Int = when (this) {
        OFF -> Player.REPEAT_MODE_OFF
        ALL -> Player.REPEAT_MODE_ALL
        ONE -> Player.REPEAT_MODE_ONE
    }

    companion object {
        fun fromPlayerRepeatMode(mode: Int): RepeatMode = when (mode) {
            Player.REPEAT_MODE_ALL -> ALL
            Player.REPEAT_MODE_ONE -> ONE
            else -> OFF
        }
    }
}

data class PlaybackUiState(
    val currentTrack: PlaybackTrack? = null,
    val queue: List<PlaybackTrack> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val playbackState: Int = Player.STATE_IDLE,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val sleepTimerRemainingMs: Long? = null,
    val sleepTimerTotalMs: Long? = null,
)

@Singleton
class PlaybackController @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val queuePreWarmer: QueuePreWarmer?,
) {
    constructor(context: Context) : this(context, queuePreWarmer = null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainExecutor: Executor = ContextCompat.getMainExecutor(context)

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var positionTickerJob: Job? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            syncFromPlayer(player)
        }
    }

    suspend fun ensureConnected(): MediaController {
        mediaController?.let { if (it.isConnected) return it }
        val existingFuture = controllerFuture
        val future = existingFuture ?: MediaController.Builder(
            context,
            SessionToken(context, ComponentName(context, FreeWavePlaybackService::class.java)),
        ).buildAsync().also { controllerFuture = it }

        val controller = future.await(mainExecutor)
        if (mediaController !== controller) {
            mediaController?.removeListener(playerListener)
            controller.addListener(playerListener)
            mediaController = controller
            syncFromPlayer(controller)
        }
        return controller
    }

    fun playTrack(track: PlaybackTrack) {
        playTracks(listOf(track), startIndex = 0)
    }

    fun playTracks(tracks: List<PlaybackTrack>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        scope.launch {
            val controller = ensureConnected()
            controller.setMediaItems(tracks.map { it.toMediaItem() }, safeIndex, 0L)
            controller.prepare()
            controller.play()
        }
    }

    fun playNext(track: PlaybackTrack) {
        scope.launch {
            val controller = ensureConnected()
            if (controller.mediaItemCount == 0) {
                controller.setMediaItem(track.toMediaItem())
                controller.prepare()
                controller.play()
            } else {
                val insertAt = (controller.currentMediaItemIndex + 1)
                    .coerceIn(0, controller.mediaItemCount)
                controller.addMediaItem(insertAt, track.toMediaItem())
            }
        }
    }

    fun addToQueue(track: PlaybackTrack) {
        scope.launch {
            val controller = ensureConnected()
            controller.addMediaItem(track.toMediaItem())
            if (controller.playbackState == Player.STATE_IDLE && controller.mediaItemCount == 1) {
                controller.prepare()
            }
        }
    }

    fun appendQueueTracks(tracks: List<PlaybackTrack>, dedupById: Boolean = true) {
        if (tracks.isEmpty()) return
        scope.launch {
            val controller = ensureConnected()
            val existingIds = if (dedupById) {
                (0 until controller.mediaItemCount).map { idx ->
                    controller.getMediaItemAt(idx).mediaId
                }.toHashSet()
            } else {
                emptySet()
            }
            val toAppend = tracks.filter { !dedupById || it.id !in existingIds }
            if (toAppend.isEmpty()) return@launch
            controller.addMediaItems(toAppend.map { it.toMediaItem() })
        }
    }

    fun replaceCurrentTrack(updatedTrack: PlaybackTrack) {
        scope.launch {
            val controller = ensureConnected()
            val idx = controller.currentMediaItemIndex
            if (idx in 0 until controller.mediaItemCount) {
                controller.replaceMediaItem(idx, updatedTrack.toMediaItem())
                controller.prepare()
                controller.play()
            } else {
                controller.setMediaItems(listOf(updatedTrack.toMediaItem()), 0, 0L)
                controller.prepare()
                controller.play()
            }
        }
    }

    fun removeFromQueue(index: Int) {
        scope.launch {
            val controller = ensureConnected()
            if (index in 0 until controller.mediaItemCount) {
                controller.removeMediaItem(index)
            }
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        scope.launch {
            val controller = ensureConnected()
            if (fromIndex in 0 until controller.mediaItemCount &&
                toIndex in 0 until controller.mediaItemCount &&
                fromIndex != toIndex
            ) {
                controller.moveMediaItem(fromIndex, toIndex)
            }
        }
    }

    fun skipToIndex(index: Int) {
        scope.launch {
            val controller = ensureConnected()
            if (index in 0 until controller.mediaItemCount) {
                controller.seekToDefaultPosition(index)
                controller.play()
            }
        }
    }

    fun togglePlayPause() {
        scope.launch {
            val controller = ensureConnected()
            if (controller.isPlaying) {
                controller.pause()
            } else {
                if (controller.playbackState == Player.STATE_IDLE && controller.mediaItemCount > 0) {
                    controller.prepare()
                }
                controller.play()
            }
        }
    }

    fun pause() {
        mediaController?.pause()
    }

    fun skipToNext() {
        scope.launch {
            val controller = ensureConnected()
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
                controller.play()
            }
        }
    }

    fun skipToPrevious() {
        scope.launch {
            val controller = ensureConnected()
            if (controller.currentPosition > 3_000L || !controller.hasPreviousMediaItem()) {
                controller.seekTo(0L)
            } else {
                controller.seekToPreviousMediaItem()
            }
            controller.play()
        }
    }

    fun seekTo(positionMs: Long) {
        mediaController?.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
    }

    fun toggleShuffle() {
        scope.launch {
            val controller = ensureConnected()
            controller.shuffleModeEnabled = !controller.shuffleModeEnabled
        }
    }

    fun cycleRepeatMode() {
        scope.launch {
            val controller = ensureConnected()
            val next = RepeatMode.fromPlayerRepeatMode(controller.repeatMode).next()
            controller.repeatMode = next.toPlayerRepeatMode()
        }
    }

    fun setVolume(volume: Float) {
        mediaController?.volume = volume.coerceIn(0f, 1f)
    }

    fun updateSleepTimerState(remainingMs: Long?, totalMs: Long?) {
        _state.update {
            it.copy(
                sleepTimerRemainingMs = remainingMs,
                sleepTimerTotalMs = totalMs,
            )
        }
    }

    private fun syncFromPlayer(player: Player) {
        val queue = (0 until player.mediaItemCount).map { idx ->
            player.getMediaItemAt(idx).toPlaybackTrack()
        }
        val currentIdx = player.currentMediaItemIndex.takeIf { it in queue.indices } ?: -1
        val currentTrack = queue.getOrNull(currentIdx)
        val duration = player.duration.takeIf { it > 0 } ?: currentTrack?.durationMs ?: 0L

        _state.update {
            it.copy(
                currentTrack = currentTrack,
                queue = queue,
                currentIndex = currentIdx,
                isPlaying = player.isPlaying,
                playbackState = player.playbackState,
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = duration,
                shuffleEnabled = player.shuffleModeEnabled,
                repeatMode = RepeatMode.fromPlayerRepeatMode(player.repeatMode),
            )
        }

        if (player.isPlaying) {
            startPositionTicker(player)
        } else {
            positionTickerJob?.cancel()
            positionTickerJob = null
        }

        if (currentIdx >= 0 && queue.size > 1) {
            queuePreWarmer?.prewarmUpcoming(
                queue = queue,
                currentIndex = currentIdx,
                repeatMode = RepeatMode.fromPlayerRepeatMode(player.repeatMode),
            )
        }
    }

    private fun startPositionTicker(player: Player) {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive && player.isPlaying) {
                _state.update {
                    it.copy(
                        positionMs = player.currentPosition.coerceAtLeast(0L),
                        durationMs = player.duration.takeIf { d -> d > 0 } ?: it.durationMs,
                    )
                }
                delay(250L)
            }
        }
    }
}

private suspend fun <T> ListenableFuture<T>.await(executor: Executor): T =
    suspendCancellableCoroutine { cont ->
        addListener(
            {
                if (isCancelled) {
                    cont.cancel()
                } else {
                    try {
                        cont.resume(get())
                    } catch (e: Throwable) {
                        cont.resumeWithException(e.cause ?: e)
                    }
                }
            },
            executor,
        )
        cont.invokeOnCancellation { cancel(false) }
    }
