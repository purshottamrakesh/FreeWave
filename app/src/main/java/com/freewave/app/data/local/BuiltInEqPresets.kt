package com.freewave.app.data.local

import com.freewave.app.data.local.entity.EqBandCodec
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.local.entity.SpatialProfile

object BuiltInEqPresets {
    const val FLAT_ID = "builtin_flat"
    const val DOLBY_SPATIAL_ID = "builtin_dolby_spatial"
    const val DEEP_BASS_ID = "builtin_deep_bass"
    const val VOCAL_CLARITY_ID = "builtin_vocal_clarity"
    const val CONCERT_HALL_ID = "builtin_concert_hall"
    const val NIGHT_MODE_ID = "builtin_night_mode"

    fun defaults(): List<EqPresetEntity> = listOf(
        EqPresetEntity(
            id = FLAT_ID,
            name = "Flat / Reference",
            isBuiltIn = true,
            preAmpDb = 0f,
            bandGainsJson = EqBandCodec.encode(List(15) { 0f }),
            stereoWidth = 1.0f,
            crossfeedLevel = 0f,
            compressorEnabled = false,
            spatialProfile = SpatialProfile.FLAT,
        ),
        EqPresetEntity(
            id = DOLBY_SPATIAL_ID,
            name = "Dolby-Style Spatial",
            isBuiltIn = true,
            preAmpDb = -2.0f,
            bandGainsJson = EqBandCodec.encode(
                listOf(2.5f, 3.0f, 2.5f, 1.5f, 0.5f, 0f, 0.5f, 1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 3.5f, 3.0f, 2.5f),
            ),
            stereoWidth = 1.5f,
            crossfeedLevel = 0.35f,
            compressorEnabled = true,
            spatialProfile = SpatialProfile.DOLBY_SPATIAL,
        ),
        EqPresetEntity(
            id = DEEP_BASS_ID,
            name = "Deep Bass",
            isBuiltIn = true,
            preAmpDb = -3.0f,
            bandGainsJson = EqBandCodec.encode(
                listOf(5.0f, 5.5f, 4.5f, 3.0f, 1.5f, 0.5f, 0f, -0.5f, 0f, 0.5f, 1.0f, 1.5f, 1.5f, 1.0f, 0.5f),
            ),
            stereoWidth = 1.15f,
            crossfeedLevel = 0.1f,
            compressorEnabled = true,
            spatialProfile = SpatialProfile.DEEP_BASS,
        ),
        EqPresetEntity(
            id = VOCAL_CLARITY_ID,
            name = "Vocal Clarity",
            isBuiltIn = true,
            preAmpDb = -1.5f,
            bandGainsJson = EqBandCodec.encode(
                listOf(-2.0f, -1.5f, -1.0f, -0.5f, 0f, 0.5f, 1.5f, 2.5f, 3.5f, 4.0f, 3.5f, 2.5f, 1.5f, 0.5f, 0f),
            ),
            stereoWidth = 1.0f,
            crossfeedLevel = 0.2f,
            compressorEnabled = false,
            spatialProfile = SpatialProfile.VOCAL_CLARITY,
        ),
        EqPresetEntity(
            id = CONCERT_HALL_ID,
            name = "Concert Hall",
            isBuiltIn = true,
            preAmpDb = -2.0f,
            bandGainsJson = EqBandCodec.encode(
                listOf(2.0f, 2.5f, 2.0f, 1.0f, 0f, -0.5f, -0.5f, 0.5f, 1.5f, 2.5f, 3.0f, 3.5f, 3.0f, 2.5f, 2.0f),
            ),
            stereoWidth = 1.65f,
            crossfeedLevel = 0.45f,
            compressorEnabled = false,
            spatialProfile = SpatialProfile.CONCERT_HALL,
        ),
        EqPresetEntity(
            id = NIGHT_MODE_ID,
            name = "Night Mode",
            isBuiltIn = true,
            preAmpDb = -1.0f,
            bandGainsJson = EqBandCodec.encode(
                listOf(-3.0f, -2.5f, -1.5f, 0f, 0.5f, 1.0f, 1.5f, 2.0f, 2.0f, 1.5f, 1.0f, 0f, -1.0f, -2.0f, -2.5f),
            ),
            stereoWidth = 0.9f,
            crossfeedLevel = 0.25f,
            compressorEnabled = true,
            spatialProfile = SpatialProfile.NIGHT_MODE,
        ),
    )
}
