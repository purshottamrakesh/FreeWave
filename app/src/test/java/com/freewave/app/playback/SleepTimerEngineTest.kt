package com.freewave.app.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerEngineTest {

    @Test
    fun countdownFadesVolumeAndFiresOnExpiry() = runTest {
        val remainingEvents = mutableListOf<Long?>()
        val volumeEvents = mutableListOf<Float>()
        var expiredCount = 0

        val engine = SleepTimerEngine(
            scope = this,
            tickMs = 1_000L,
            fadeWindowMs = 3_000L,
            onRemainingChanged = { remainingEvents += it },
            onVolumeChanged = { volumeEvents += it },
            onExpired = { expiredCount++ },
        )

        engine.start(durationMs = 5_000L)
        runCurrent()
        assertEquals(5_000L, remainingEvents.last())

        // After 2 seconds: still above fade window (3s remaining)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(3_000L, remainingEvents.last())

        // After 3 seconds: inside fade window (2s remaining -> ~0.683 volume)
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(volumeEvents.any { it < 1.0f && it > 0.05f })

        // After 5 seconds total: expired and volume restored to 1.0f
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, expiredCount)
        assertEquals(1.0f, volumeEvents.last(), 0.001f)
        assertNull(remainingEvents.last())
    }

    @Test
    fun cancelStopsTimerAndRestoresVolumeWithoutExpiring() = runTest {
        val volumeEvents = mutableListOf<Float>()
        var expired = false

        val engine = SleepTimerEngine(
            scope = this,
            tickMs = 1_000L,
            fadeWindowMs = 4_000L,
            onRemainingChanged = {},
            onVolumeChanged = { volumeEvents += it },
            onExpired = { expired = true },
        )

        engine.start(durationMs = 4_000L)
        advanceTimeBy(2_000L)
        runCurrent()
        assertTrue(volumeEvents.any { it < 1.0f })

        engine.cancel(resetVolume = true)
        advanceTimeBy(5_000L)
        runCurrent()

        assertFalse(expired)
        assertEquals(1.0f, volumeEvents.last(), 0.001f)
    }

    @Test
    fun restartingTimerPreservesNewTotalDuration() = runTest {
        var totalMs: Long? = null
        var remainingMs: Long? = null

        val engine = SleepTimerEngine(
            scope = this,
            tickMs = 1_000L,
            fadeWindowMs = 2_000L,
            onRemainingChanged = { remainingMs = it },
            onVolumeChanged = {},
            onExpired = {},
            onTotalChanged = { totalMs = it },
        )

        engine.start(durationMs = 5_000L)
        runCurrent()
        assertEquals(5_000L, totalMs)
        assertEquals(5_000L, remainingMs)

        engine.start(durationMs = 60_000L)
        runCurrent()
        assertEquals(60_000L, totalMs)
        assertEquals(60_000L, remainingMs)
    }

    @Test
    fun parseCustomSleepDurationValidatesMinutesAndSeconds() {
        assertEquals(90_000L, parseCustomSleepDurationMs("1", "30"))
        assertEquals(45_000L, parseCustomSleepDurationMs("", "45"))
        assertEquals(600_000L, parseCustomSleepDurationMs("10", ""))
        assertEquals(24L * 60L * 60L * 1_000L, parseCustomSleepDurationMs("5000", "0"))
        assertNull(parseCustomSleepDurationMs("0", "0"))
        assertNull(parseCustomSleepDurationMs("", ""))
        assertNull(parseCustomSleepDurationMs("abc", "10"))
    }
}
