package com.freewave.app.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Pure coroutine countdown timer with smooth volume fade-out during the final [fadeWindowMs].
 */
class SleepTimerEngine(
    private val scope: CoroutineScope,
    private val tickMs: Long = 1_000L,
    private val fadeWindowMs: Long = 5_000L,
    private val onRemainingChanged: (Long?) -> Unit,
    private val onVolumeChanged: (Float) -> Unit,
    private val onExpired: () -> Unit,
) {
    private var timerJob: Job? = null

    fun start(durationMs: Long) {
        cancel(resetVolume = true)
        if (durationMs <= 0L) return

        val effectiveFadeMs = min(durationMs, fadeWindowMs).coerceAtLeast(1L)
        timerJob = scope.launch {
            var remaining = durationMs
            onRemainingChanged(remaining)
            while (isActive && remaining > 0L) {
                val step = min(tickMs, remaining)
                delay(step)
                remaining -= step
                onRemainingChanged(remaining.takeIf { it > 0L })

                if (remaining in 1L..effectiveFadeMs) {
                    val fraction = remaining.toFloat() / effectiveFadeMs.toFloat()
                    val volume = (0.05f + 0.95f * fraction).coerceIn(0.05f, 1.0f)
                    onVolumeChanged(volume)
                }
            }
            if (isActive) {
                onExpired()
                onVolumeChanged(1.0f)
                onRemainingChanged(null)
            }
        }
    }

    fun cancel(resetVolume: Boolean = true) {
        timerJob?.cancel()
        timerJob = null
        if (resetVolume) {
            onVolumeChanged(1.0f)
        }
        onRemainingChanged(null)
    }
}

@Singleton
class SleepTimerController @Inject constructor(
    private val playbackController: PlaybackController,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val engine = SleepTimerEngine(
        scope = scope,
        onRemainingChanged = playbackController::updateSleepTimerRemaining,
        onVolumeChanged = playbackController::setVolume,
        onExpired = playbackController::pause,
    )

    fun startMinutes(minutes: Int) {
        if (minutes <= 0) {
            cancel()
        } else {
            engine.start(minutes * 60_000L)
        }
    }

    fun startDurationMs(durationMs: Long) {
        engine.start(durationMs)
    }

    fun cancel() {
        engine.cancel(resetVolume = true)
    }
}
