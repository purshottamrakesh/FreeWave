package com.freewave.app.playback.dsp

import android.os.SystemClock
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Pure helper computing smooth volume-ramp gain [0.08f..1.0f] across track end (fade-out) and
 * start of an auto-transitioned track (fade-in) when [crossfadeMs] > 0.
 */
internal fun computeCrossfadeGain(
    positionMs: Long,
    durationMs: Long,
    elapsedSinceAutoTransitionMs: Long?,
    crossfadeMs: Int,
    hasNextTrack: Boolean,
    isRepeatOne: Boolean,
): Float {
    if (crossfadeMs <= 0) return 1.0f
    val rampMs = (crossfadeMs / 2L).coerceIn(250L, 6_000L)

    var fadeIn = 1.0f
    if (elapsedSinceAutoTransitionMs != null && elapsedSinceAutoTransitionMs in 0L until rampMs) {
        fadeIn = (0.08f + 0.92f * (elapsedSinceAutoTransitionMs.toFloat() / rampMs.toFloat()))
            .coerceIn(0.08f, 1.0f)
    }

    var fadeOut = 1.0f
    if (hasNextTrack && !isRepeatOne && durationMs > crossfadeMs + 1_000L && positionMs >= 0L) {
        val remainingMs = durationMs - positionMs
        if (remainingMs in 0L until rampMs) {
            fadeOut = (0.08f + 0.92f * (remainingMs.toFloat() / rampMs.toFloat()))
                .coerceIn(0.08f, 1.0f)
        }
    }

    return min(fadeIn, fadeOut)
}

/**
 * Coordinates track-boundary crossfade volume ramping (`0s–12s`) via [SpatialAudioProcessor.setCrossfadeGain]
 * so it composes cleanly alongside [com.freewave.app.playback.SleepTimerController] without fighting `player.volume`.
 */
class CrossfadeRampController(
    private val scope: CoroutineScope,
    private val spatialAudioProcessor: SpatialAudioProcessor,
) {
    private var rampJob: Job? = null
    private var crossfadeMs: Int = 0
    private var autoTransitionStartedAtElapsedMs: Long? = null

    fun setCrossfadeMs(durationMs: Int, player: Player?) {
        crossfadeMs = durationMs.coerceIn(0, 12_000)
        if (crossfadeMs == 0) {
            stopAndReset()
        } else if (player != null) {
            syncLoop(player)
        }
    }

    fun onMediaItemAutoTransition(player: Player) {
        if (crossfadeMs > 0) {
            autoTransitionStartedAtElapsedMs = SystemClock.elapsedRealtime()
            syncLoop(player)
        }
    }

    fun onIsPlayingChanged(player: Player, isPlaying: Boolean) {
        if (isPlaying && crossfadeMs > 0) {
            syncLoop(player)
        } else {
            rampJob?.cancel()
            rampJob = null
            if (!isPlaying) {
                spatialAudioProcessor.setCrossfadeGain(1.0f)
            }
        }
    }

    fun stopAndReset() {
        rampJob?.cancel()
        rampJob = null
        autoTransitionStartedAtElapsedMs = null
        spatialAudioProcessor.setCrossfadeGain(1.0f)
    }

    private fun syncLoop(player: Player) {
        if (rampJob?.isActive == true || crossfadeMs <= 0) return
        rampJob = scope.launch {
            while (isActive && crossfadeMs > 0 && player.isPlaying) {
                val elapsed = autoTransitionStartedAtElapsedMs?.let { start ->
                    val diff = SystemClock.elapsedRealtime() - start
                    if (diff > crossfadeMs) {
                        autoTransitionStartedAtElapsedMs = null
                        null
                    } else {
                        diff
                    }
                }
                val gain = computeCrossfadeGain(
                    positionMs = player.currentPosition,
                    durationMs = player.duration,
                    elapsedSinceAutoTransitionMs = elapsed,
                    crossfadeMs = crossfadeMs,
                    hasNextTrack = player.hasNextMediaItem(),
                    isRepeatOne = player.repeatMode == Player.REPEAT_MODE_ONE,
                )
                spatialAudioProcessor.setCrossfadeGain(gain)
                delay(100L)
            }
            spatialAudioProcessor.setCrossfadeGain(1.0f)
        }
    }
}
