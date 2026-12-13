package com.freewave.app.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

private const val MAX_CUSTOM_SLEEP_MS = 24L * 60L * 60L * 1_000L

data class SleepTimerStatus(
    val remainingMs: Long? = null,
    val totalDurationMs: Long? = null,
)

@Singleton
class SleepTimerStateHolder @Inject constructor() {
    private val _status = MutableStateFlow(SleepTimerStatus())
    val status: StateFlow<SleepTimerStatus> = _status.asStateFlow()

    fun update(remainingMs: Long?, totalDurationMs: Long?) {
        _status.value = SleepTimerStatus(
            remainingMs = remainingMs,
            totalDurationMs = totalDurationMs,
        )
    }
}

/**
 * Parses user-entered minutes and seconds strings into a bounded positive sleep timer duration in ms,
 * or null if both inputs are empty/non-positive/invalid.
 */
fun parseCustomSleepDurationMs(minutesText: String, secondsText: String): Long? {
    val mins = minutesText.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()
        ?: if (minutesText.isBlank()) 0L else return null
    val secs = secondsText.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()
        ?: if (secondsText.isBlank()) 0L else return null
    if (mins < 0L || secs < 0L) return null
    val totalMs = ((mins * 60L) + secs) * 1_000L
    if (totalMs <= 0L) return null
    return totalMs.coerceAtMost(MAX_CUSTOM_SLEEP_MS)
}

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
    private val onTotalChanged: (Long?) -> Unit = {},
) {
    private var timerJob: Job? = null

    fun start(durationMs: Long) {
        cancel(resetVolume = true)
        if (durationMs <= 0L) return

        onTotalChanged(durationMs)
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
                onTotalChanged(null)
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
        onTotalChanged(null)
        onRemainingChanged(null)
    }
}

@Singleton
class SleepTimerController @Inject constructor(
    private val playbackController: PlaybackController,
    private val stateHolder: SleepTimerStateHolder,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeTotalDurationMs: Long? = null

    private val engine = SleepTimerEngine(
        scope = scope,
        onTotalChanged = { total -> activeTotalDurationMs = total },
        onRemainingChanged = { remaining ->
            val total = if (remaining != null) activeTotalDurationMs else null
            stateHolder.update(remainingMs = remaining, totalDurationMs = total)
            playbackController.updateSleepTimerState(remainingMs = remaining, totalMs = total)
        },
        onVolumeChanged = playbackController::setVolume,
        onExpired = playbackController::pause,
    )

    fun startMinutes(minutes: Int) {
        if (minutes <= 0) {
            cancel()
        } else {
            startDurationMs(minutes * 60_000L)
        }
    }

    fun startDurationMs(durationMs: Long) {
        if (durationMs <= 0L) {
            cancel()
            return
        }
        val clamped = durationMs.coerceAtMost(MAX_CUSTOM_SLEEP_MS)
        activeTotalDurationMs = clamped
        engine.start(clamped)
    }

    fun cancel() {
        activeTotalDurationMs = null
        engine.cancel(resetVolume = true)
    }
}
