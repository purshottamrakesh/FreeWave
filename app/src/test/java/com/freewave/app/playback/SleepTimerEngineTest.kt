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
}
