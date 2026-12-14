package com.freewave.app.playback.dsp

import android.media.audiofx.DynamicsProcessing
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.freewave.app.data.local.BuiltInEqPresets
import com.freewave.app.data.local.entity.EqBandCodec
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.local.entity.decodedBandGains
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class DynamicsStatus(
    val dynamicsSupported: Boolean = true,
    val attachedSessionId: Int = 0,
    val compressorActive: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Manages Android API 28+ [DynamicsProcessing] safely on ExoPlayer's active audio session ID:
 * - 15-band parametric Post-EQ mapped to geometric upper cutoffs covering 25 Hz–16 kHz
 * - Pre-amp input gain
 * - Optional 3-band multi-band dynamic compressor (MBC)
 * - Always-on output Limiter to prevent digital clipping on boosted bass curves
 */
@OptIn(UnstableApi::class)
@Singleton
class AudioEffectsController @Inject constructor() {

    private companion object {
        const val PRIORITY = 0
        const val CHANNEL_COUNT = 2
        const val MBC_BAND_COUNT = 3
        val POST_EQ_BAND_UPPER_CUTOFFS_HZ = floatArrayOf(
            32f, 50f, 80f, 125f, 200f, 315f, 500f, 800f,
            1_250f, 2_000f, 3_150f, 5_000f, 8_000f, 12_500f, 20_000f,
        )
    }

    private val _status = MutableStateFlow(DynamicsStatus())
    val status: StateFlow<DynamicsStatus> = _status.asStateFlow()

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var attachedSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var currentPreset: EqPresetEntity = BuiltInEqPresets.defaults().first()

    @Synchronized
    fun attachToSession(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId <= 0) {
            release()
            return
        }
        if (audioSessionId == attachedSessionId && dynamicsProcessing != null) {
            return
        }
        releaseInternal()
        attachedSessionId = audioSessionId

        runCatching {
            val gains = currentPreset.decodedBandGains()
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                CHANNEL_COUNT,
                /* preEqInUse = */ false,
                /* preEqBandCount = */ 0,
                /* mbcInUse = */ true,
                /* mbcBandCount = */ MBC_BAND_COUNT,
                /* postEqInUse = */ true,
                /* postEqBandCount = */ EqBandCodec.BAND_FREQUENCIES_HZ.size,
                /* limiterInUse = */ true,
            )
                .setPreferredFrameDuration(10f)
                .setInputGainAllChannelsTo(currentPreset.preAmpDb.coerceIn(-15f, 15f))
                .setMbcAllChannelsTo(buildMbc(currentPreset.compressorEnabled))
                .setPostEqAllChannelsTo(buildPostEq(gains))
                .setLimiterAllChannelsTo(buildLimiter())
                .build()

            DynamicsProcessing(PRIORITY, audioSessionId, config).apply {
                enabled = true
            }
        }.onSuccess { effect ->
            dynamicsProcessing = effect
            _status.value = DynamicsStatus(
                dynamicsSupported = true,
                attachedSessionId = audioSessionId,
                compressorActive = currentPreset.compressorEnabled,
                errorMessage = null,
            )
        }.onFailure { err ->
            dynamicsProcessing = null
            _status.value = DynamicsStatus(
                dynamicsSupported = false,
                attachedSessionId = audioSessionId,
                compressorActive = false,
                errorMessage = err.message ?: "Hardware DynamicsProcessing unavailable",
            )
        }
    }

    @Synchronized
    fun applyPreset(preset: EqPresetEntity) {
        currentPreset = preset
        val effect = dynamicsProcessing ?: return
        val gains = preset.decodedBandGains()

        runCatching {
            effect.setInputGainAllChannelsTo(preset.preAmpDb.coerceIn(-15f, 15f))
            for (bandIdx in POST_EQ_BAND_UPPER_CUTOFFS_HZ.indices) {
                val gain = gains.getOrElse(bandIdx) { 0f }.coerceIn(-15f, 15f)
                effect.setPostEqBandAllChannelsTo(
                    bandIdx,
                    DynamicsProcessing.EqBand(
                        true,
                        POST_EQ_BAND_UPPER_CUTOFFS_HZ[bandIdx],
                        gain,
                    ),
                )
            }
            effect.setMbcAllChannelsTo(buildMbc(preset.compressorEnabled))
            effect.setLimiterAllChannelsTo(buildLimiter())
            _status.value = _status.value.copy(
                dynamicsSupported = true,
                compressorActive = preset.compressorEnabled,
                errorMessage = null,
            )
        }.onFailure { err ->
            _status.value = _status.value.copy(
                dynamicsSupported = false,
                errorMessage = err.message ?: "Failed updating DynamicsProcessing",
            )
        }
    }

    @Synchronized
    fun release() {
        releaseInternal()
        attachedSessionId = C.AUDIO_SESSION_ID_UNSET
        _status.value = _status.value.copy(attachedSessionId = 0, compressorActive = false)
    }

    private fun releaseInternal() {
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
    }

    private fun buildPostEq(gains: List<Float>): DynamicsProcessing.Eq {
        val eq = DynamicsProcessing.Eq(true, true, POST_EQ_BAND_UPPER_CUTOFFS_HZ.size)
        for (i in POST_EQ_BAND_UPPER_CUTOFFS_HZ.indices) {
            val gain = gains.getOrElse(i) { 0f }.coerceIn(-15f, 15f)
            eq.setBand(
                i,
                DynamicsProcessing.EqBand(true, POST_EQ_BAND_UPPER_CUTOFFS_HZ[i], gain),
            )
        }
        return eq
    }

    private fun buildMbc(enabled: Boolean): DynamicsProcessing.Mbc {
        val mbc = DynamicsProcessing.Mbc(true, enabled, MBC_BAND_COUNT)
        // Low band: tight warm punch
        mbc.setBand(
            0,
            DynamicsProcessing.MbcBand(
                enabled,
                /* cutoffFrequency = */ 250f,
                /* attackTime = */ 12f,
                /* releaseTime = */ 110f,
                /* ratio = */ 2.2f,
                /* threshold = */ -20f,
                /* kneeWidth = */ 6f,
                /* noiseGateThreshold = */ -90f,
                /* expanderRatio = */ 1.0f,
                /* preGain = */ 0f,
                /* postGain = */ 0.5f,
            ),
        )
        // Mid band: vocal/presence control
        mbc.setBand(
            1,
            DynamicsProcessing.MbcBand(
                enabled,
                /* cutoffFrequency = */ 2_500f,
                /* attackTime = */ 8f,
                /* releaseTime = */ 90f,
                /* ratio = */ 1.9f,
                /* threshold = */ -18f,
                /* kneeWidth = */ 6f,
                /* noiseGateThreshold = */ -90f,
                /* expanderRatio = */ 1.0f,
                /* preGain = */ 0f,
                /* postGain = */ 0.4f,
            ),
        )
        // High band: de-harsh sibilance shimmer
        mbc.setBand(
            2,
            DynamicsProcessing.MbcBand(
                enabled,
                /* cutoffFrequency = */ 20_000f,
                /* attackTime = */ 5f,
                /* releaseTime = */ 80f,
                /* ratio = */ 1.8f,
                /* threshold = */ -18f,
                /* kneeWidth = */ 5f,
                /* noiseGateThreshold = */ -90f,
                /* expanderRatio = */ 1.0f,
                /* preGain = */ 0f,
                /* postGain = */ 0.3f,
            ),
        )
        return mbc
    }

    private fun buildLimiter(): DynamicsProcessing.Limiter =
        DynamicsProcessing.Limiter(
            /* inUse = */ true,
            /* enabled = */ true,
            /* linkGroup = */ 0,
            /* attackTime = */ 1.0f,
            /* releaseTime = */ 60.0f,
            /* ratio = */ 10.0f,
            /* threshold = */ -1.5f,
            /* postGain = */ 0.0f,
        )
}
