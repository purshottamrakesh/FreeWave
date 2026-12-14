package com.freewave.app.playback.dsp

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Live audio-reactive PCM frequency energy snapshot emitted by [SpatialAudioProcessor].
 */
data class AudioSpectrumSnapshot(
    val bands: List<Float> = List(BAND_COUNT) { 0f },
    val bassEnergy: Float = 0f,
    val midEnergy: Float = 0f,
    val trebleEnergy: Float = 0f,
    val rmsLevel: Float = 0f,
    val isSignalPresent: Boolean = false,
) {
    companion object {
        const val BAND_COUNT = 12
        val CENTER_FREQUENCIES_HZ = floatArrayOf(
            60f, 110f, 200f, 350f, 600f, 1_000f,
            1_600f, 2_500f, 4_000f, 6_300f, 10_000f, 14_000f,
        )
        val SILENT = AudioSpectrumSnapshot()
    }
}

/**
 * Pure Mid-Side stereo matrix transformation for one stereo frame without crossfeed memory.
 * Preserves identity exactly when [stereoWidth] == 1.0f.
 */
internal fun transformMidSideStereo(
    left: Float,
    right: Float,
    stereoWidth: Float,
): Pair<Float, Float> {
    val w = stereoWidth.coerceIn(0f, 1.75f)
    if (w == 1.0f) return left to right
    val mid = 0.5f * (left + right)
    val side = 0.5f * (left - right) * w
    val comp = if (w > 1.0f) 1f / (1f + (w - 1.0f) * 0.14f) else 1f
    return ((mid + side) * comp) to ((mid - side) * comp)
}

/**
 * Soft knee saturation above 0.92 linear amplitude so boosted DSP gains avoid harsh digital wrap/clip.
 */
internal fun softClipSample(sample: Float): Float {
    val absX = kotlin.math.abs(sample)
    if (absX <= 0.92f) return sample
    val sign = if (sample >= 0f) 1f else -1f
    val excess = (absX - 0.92f) / 0.075f
    return sign * (0.92f + 0.075f * tanh(excess))
}

/**
 * Computes linear ReplayGain multiplier from track integrated loudness vs user target LUFS.
 */
fun computeReplayGainLinear(
    trackLoudnessDb: Float?,
    targetLufs: Float,
    enabled: Boolean,
): Float {
    if (!enabled || trackLoudnessDb == null || !trackLoudnessDb.isFinite()) return 1.0f
    val deltaDb = (targetLufs - trackLoudnessDb).coerceIn(-12f, 12f)
    return 10f.pow(deltaDb / 20f).coerceIn(0.25f, 4.0f)
}

/**
 * Zero-allocation circular-window Goertzel multi-band analyzer computing 12 log-spaced spectrum bins.
 */
internal class GoertzelSpectrumAnalyzer(
    private val windowSize: Int = 512,
    private val emitIntervalSamples: Int = 1_536,
) {
    private val freqs = AudioSpectrumSnapshot.CENTER_FREQUENCIES_HZ
    private val ring = FloatArray(windowSize)
    private val hann = FloatArray(windowSize) { idx ->
        (0.5 * (1.0 - cos((2.0 * PI * idx) / (windowSize - 1)))).toFloat()
    }
    private val coeffs = FloatArray(freqs.size)
    private val smoothed = FloatArray(freqs.size)

    private var sampleRate = 44_100
    private var ringCursor = 0
    private var filled = 0
    private var sinceLastEmit = 0

    init {
        recomputeCoefficients(sampleRate)
    }

    fun configure(sampleRateHz: Int) {
        sampleRate = sampleRateHz.coerceIn(8_000, 192_000)
        recomputeCoefficients(sampleRate)
        reset()
    }

    fun reset() {
        ring.fill(0f)
        smoothed.fill(0f)
        ringCursor = 0
        filled = 0
        sinceLastEmit = 0
    }

    fun pushSample(monoSample: Float, onSnapshot: (AudioSpectrumSnapshot) -> Unit) {
        ring[ringCursor] = monoSample
        ringCursor = (ringCursor + 1) % windowSize
        if (filled < windowSize) filled++
        sinceLastEmit++

        if (sinceLastEmit >= emitIntervalSamples && filled >= windowSize) {
            sinceLastEmit = 0
            onSnapshot(computeSnapshot())
        }
    }

    private fun recomputeCoefficients(sr: Int) {
        for (b in freqs.indices) {
            val omega = (2.0 * PI * freqs[b].coerceAtMost(sr * 0.45f)) / sr.toDouble()
            coeffs[b] = (2.0 * cos(omega)).toFloat()
        }
    }

    private fun computeSnapshot(): AudioSpectrumSnapshot {
        var energySumSq = 0f
        for (i in 0 until windowSize) {
            val s = ring[i]
            energySumSq += s * s
        }
        val rms = sqrt(energySumSq / windowSize.toFloat()).coerceIn(0f, 1f)
        if (rms < 0.0015f) {
            for (b in smoothed.indices) {
                smoothed[b] *= 0.65f
            }
            val quiet = smoothed.all { it < 0.01f }
            if (quiet) return AudioSpectrumSnapshot.SILENT
        }

        val scale = 2.0f / windowSize.toFloat()
        for (b in freqs.indices) {
            val coeff = coeffs[b]
            var s0: Float
            var s1 = 0f
            var s2 = 0f
            var idx = ringCursor
            for (n in 0 until windowSize) {
                val windowed = ring[idx] * hann[n]
                s0 = windowed + coeff * s1 - s2
                s2 = s1
                s1 = s0
                idx++
                if (idx == windowSize) idx = 0
            }
            val magSq = (s1 * s1 + s2 * s2 - s1 * s2 * coeff).coerceAtLeast(0f)
            val mag = sqrt(magSq) * scale
            // Perceptual compression curve so quiet highs and energetic bass both read cleanly.
            val normalized = (mag * 3.8f).pow(0.68f).coerceIn(0f, 1f)
            smoothed[b] = if (normalized > smoothed[b]) {
                smoothed[b] * 0.35f + normalized * 0.65f
            } else {
                smoothed[b] * 0.72f + normalized * 0.28f
            }
        }

        val bandsList = smoothed.toList()
        val bass = ((bandsList[0] + bandsList[1] + bandsList[2]) / 3f).coerceIn(0f, 1f)
        val mid = ((bandsList[3] + bandsList[4] + bandsList[5] + bandsList[6] + bandsList[7]) / 5f).coerceIn(0f, 1f)
        val treble = ((bandsList[8] + bandsList[9] + bandsList[10] + bandsList[11]) / 4f).coerceIn(0f, 1f)
        return AudioSpectrumSnapshot(
            bands = bandsList,
            bassEnergy = bass,
            midEnergy = mid,
            trebleEnergy = treble,
            rmsLevel = (rms * 2.2f).coerceIn(0f, 1f),
            isSignalPresent = rms >= 0.0015f || bandsList.any { it >= 0.02f },
        )
    }
}

/**
 * Custom ExoPlayer [BaseAudioProcessor] applying deterministic stereo Mid-Side widening/narrowing,
 * binaural headphone crossfeed with early reflections, ReplayGain/crossfade gain envelopes, and
 * real-time multi-band PCM spectrum capture for UI visualizers.
 */
@OptIn(UnstableApi::class)
@Singleton
class SpatialAudioProcessor @Inject constructor() : BaseAudioProcessor() {

    private companion object {
        const val MAX_RING_SAMPLES = 2_048
    }

    @Volatile
    var stereoWidth: Float = 1.0f
        private set

    @Volatile
    var crossfeedLevel: Float = 0.0f
        private set

    @Volatile
    private var replayGainLinear: Float = 1.0f

    @Volatile
    private var crossfadeGain: Float = 1.0f

    private val _spectrum = MutableStateFlow(AudioSpectrumSnapshot.SILENT)
    val spectrum: StateFlow<AudioSpectrumSnapshot> = _spectrum.asStateFlow()

    private val analyzer = GoertzelSpectrumAnalyzer()
    private val ringL = FloatArray(MAX_RING_SAMPLES)
    private val ringR = FloatArray(MAX_RING_SAMPLES)
    private var ringWritePos = 0
    private var itdDelaySamples = 14
    private var earlyDelaySamples = 96
    private var lpCrossL = 0f
    private var lpCrossR = 0f

    fun updateSpatialParams(width: Float, crossfeed: Float) {
        stereoWidth = width.coerceIn(0f, 1.75f)
        crossfeedLevel = crossfeed.coerceIn(0f, 0.85f)
    }

    fun updateReplayGainLinear(linearGain: Float) {
        replayGainLinear = linearGain.coerceIn(0.25f, 4.0f)
    }

    fun setCrossfadeGain(gain: Float) {
        crossfadeGain = gain.coerceIn(0f, 1f)
    }

    fun resetSpectrumToSilent() {
        analyzer.reset()
        _spectrum.value = AudioSpectrumSnapshot.SILENT
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        if (inputAudioFormat.channelCount <= 0) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        itdDelaySamples = (sr * 0.00028f).toInt().coerceIn(4, 128)
        earlyDelaySamples = (sr * 0.0024f).toInt().coerceIn(16, MAX_RING_SAMPLES - 1)
        analyzer.configure(sr)
        return inputAudioFormat
    }

    override fun isActive(): Boolean = outputAudioFormat != AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val outputBuffer = replaceOutputBuffer(remaining)
        val channels = inputAudioFormat.channelCount
        val encoding = inputAudioFormat.encoding
        val gain = replayGainLinear * crossfadeGain

        if (channels == 2) {
            processStereo(inputBuffer, outputBuffer, encoding, gain)
        } else {
            processMultichannel(inputBuffer, outputBuffer, encoding, channels, gain)
        }

        outputBuffer.flip()
    }

    private fun processStereo(
        input: ByteBuffer,
        output: ByteBuffer,
        encoding: Int,
        gain: Float,
    ) {
        val width = stereoWidth
        val crossfeed = crossfeedLevel
        val bytesPerFrame = if (encoding == C.ENCODING_PCM_FLOAT) 8 else 4
        val frameCount = input.remaining() / bytesPerFrame

        for (f in 0 until frameCount) {
            val rawL = readSampleNormalized(input, encoding) * gain
            val rawR = readSampleNormalized(input, encoding) * gain

            val (msL, msR) = transformMidSideStereo(rawL, rawR, width)

            val outL: Float
            val outR: Float
            if (crossfeed > 0.005f) {
                ringL[ringWritePos] = msL
                ringR[ringWritePos] = msR

                val itdIdx = (ringWritePos - itdDelaySamples + MAX_RING_SAMPLES) % MAX_RING_SAMPLES
                val earlyIdx = (ringWritePos - earlyDelaySamples + MAX_RING_SAMPLES) % MAX_RING_SAMPLES

                val delayedR = ringR[itdIdx]
                val delayedL = ringL[itdIdx]
                lpCrossR += 0.25f * (delayedR - lpCrossR)
                lpCrossL += 0.25f * (delayedL - lpCrossL)

                val earlyR = ringR[earlyIdx]
                val earlyL = ringL[earlyIdx]
                val earlyScale = if (width > 1.05f) 0.11f * crossfeed else 0.05f * crossfeed

                val dryMix = 1f - 0.30f * crossfeed
                val crossMix = 0.38f * crossfeed
                outL = softClipSample(msL * dryMix + lpCrossR * crossMix + earlyR * earlyScale)
                outR = softClipSample(msR * dryMix + lpCrossL * crossMix + earlyL * earlyScale)

                ringWritePos = (ringWritePos + 1) % MAX_RING_SAMPLES
            } else {
                outL = softClipSample(msL)
                outR = softClipSample(msR)
            }

            writeSampleNormalized(output, encoding, outL)
            writeSampleNormalized(output, encoding, outR)
            analyzer.pushSample((outL + outR) * 0.5f) { snapshot ->
                _spectrum.value = snapshot
            }
        }
    }

    private fun processMultichannel(
        input: ByteBuffer,
        output: ByteBuffer,
        encoding: Int,
        channels: Int,
        gain: Float,
    ) {
        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameCount = input.remaining() / (bytesPerSample * channels)
        val invChannels = 1f / channels.toFloat()

        for (f in 0 until frameCount) {
            var monoSum = 0f
            for (c in 0 until channels) {
                val processed = softClipSample(readSampleNormalized(input, encoding) * gain)
                monoSum += processed
                writeSampleNormalized(output, encoding, processed)
            }
            analyzer.pushSample(monoSum * invChannels) { snapshot ->
                _spectrum.value = snapshot
            }
        }
    }

    private fun readSampleNormalized(buffer: ByteBuffer, encoding: Int): Float =
        if (encoding == C.ENCODING_PCM_FLOAT) {
            buffer.getFloat()
        } else {
            buffer.getShort().toFloat() / 32_768f
        }

    private fun writeSampleNormalized(buffer: ByteBuffer, encoding: Int, sample: Float) {
        if (encoding == C.ENCODING_PCM_FLOAT) {
            buffer.putFloat(sample.coerceIn(-1f, 1f))
        } else {
            val scaled = (sample * 32_767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            buffer.putShort(scaled.toShort())
        }
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        clearFilterState()
    }

    override fun onReset() {
        clearFilterState()
    }

    private fun clearFilterState() {
        ringL.fill(0f)
        ringR.fill(0f)
        ringWritePos = 0
        lpCrossL = 0f
        lpCrossR = 0f
        resetSpectrumToSilent()
    }
}
