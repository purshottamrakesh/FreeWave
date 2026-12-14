package com.freewave.app.playback.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@UnstableApi
class SpatialAudioProcessorTest {

    @Test
    fun midSideMatrixPreservesIdentityCollapsesMonoAndWidensStereo() {
        val (idL, idR) = transformMidSideStereo(0.6f, -0.2f, stereoWidth = 1.0f)
        assertEquals(0.6f, idL, 1e-5f)
        assertEquals(-0.2f, idR, 1e-5f)

        val (monoL, monoR) = transformMidSideStereo(0.6f, -0.2f, stereoWidth = 0.0f)
        assertEquals(0.2f, monoL, 1e-5f)
        assertEquals(0.2f, monoR, 1e-5f)

        val (wideL, wideR) = transformMidSideStereo(0.6f, -0.2f, stereoWidth = 1.65f)
        assertTrue(abs(wideL - wideR) > abs(0.6f - (-0.2f)))
    }

    @Test
    fun softClipCapsExtremeSamplesWithoutSignInversion() {
        assertEquals(0.5f, softClipSample(0.5f), 1e-5f)
        val clippedPos = softClipSample(2.5f)
        val clippedNeg = softClipSample(-2.5f)
        assertTrue(clippedPos in 0.92f..1.0f)
        assertTrue(clippedNeg in -1.0f..-0.92f)
    }

    @Test
    fun spatialProcessorModulatesPcm16AndCaptures1kHzSpectrumPeak() {
        val processor = SpatialAudioProcessor()
        val sampleRate = 48_000
        processor.configure(AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT))
        processor.updateSpatialParams(width = 1.5f, crossfeed = 0.25f)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        val frames = 2_048
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val sample1k = (sin(2.0 * PI * 1_000.0 * i / sampleRate) * 16_000.0).toInt().toShort()
            val sampleRight = (sample1k * 0.5f).toInt().toShort()
            input.putShort(sample1k)
            input.putShort(sampleRight)
        }
        input.flip()

        processor.queueInput(input)
        val output = processor.getOutput()
        assertEquals(frames * 4, output.remaining())

        val snapshot = processor.spectrum.value
        assertTrue(snapshot.isSignalPresent)
        assertTrue(snapshot.midEnergy > snapshot.bassEnergy)
        assertTrue(snapshot.midEnergy > snapshot.trebleEnergy)

        processor.reset()
        assertFalse(processor.spectrum.value.isSignalPresent)
    }

    @Test
    fun spatialProcessorHandlesPcmFloatMonoCollapseCleanly() {
        val processor = SpatialAudioProcessor()
        processor.configure(AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT))
        processor.updateSpatialParams(width = 0.0f, crossfeed = 0.0f)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        val frames = 64
        val input = ByteBuffer.allocateDirect(frames * 8).order(ByteOrder.nativeOrder())
        repeat(frames) {
            input.putFloat(0.8f)
            input.putFloat(-0.2f)
        }
        input.flip()

        processor.queueInput(input)
        val output = processor.getOutput()
        assertEquals(frames * 8, output.remaining())
        repeat(frames) {
            val outL = output.getFloat()
            val outR = output.getFloat()
            assertEquals(0.3f, outL, 1e-4f)
            assertEquals(0.3f, outR, 1e-4f)
        }
    }

    @Test
    fun replayGainAndCrossfadeEnvelopesComputeBoundedGains() {
        assertEquals(1.0f, computeReplayGainLinear(-20f, -14f, enabled = false), 1e-5f)
        assertEquals(1.0f, computeReplayGainLinear(null, -14f, enabled = true), 1e-5f)
        val boosted = computeReplayGainLinear(-20f, -14f, enabled = true)
        assertEquals(1.995f, boosted, 0.02f)

        // Crossfade disabled returns 1.0f
        assertEquals(
            1.0f,
            computeCrossfadeGain(
                positionMs = 199_000L,
                durationMs = 200_000L,
                elapsedSinceAutoTransitionMs = 200L,
                crossfadeMs = 0,
                hasNextTrack = true,
                isRepeatOne = false,
            ),
            1e-5f,
        )

        // End-of-track ramp fades smoothly below 1.0f
        val endGain = computeCrossfadeGain(
            positionMs = 198_500L,
            durationMs = 200_000L,
            elapsedSinceAutoTransitionMs = null,
            crossfadeMs = 6_000,
            hasNextTrack = true,
            isRepeatOne = false,
        )
        assertTrue(endGain in 0.08f..0.75f)

        // Repeat One skips end fade-out
        val repeatOneGain = computeCrossfadeGain(
            positionMs = 198_500L,
            durationMs = 200_000L,
            elapsedSinceAutoTransitionMs = null,
            crossfadeMs = 6_000,
            hasNextTrack = true,
            isRepeatOne = true,
        )
        assertEquals(1.0f, repeatOneGain, 1e-5f)
    }
}
