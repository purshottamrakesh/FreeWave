package com.freewave.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Entity(tableName = "eq_presets")
data class EqPresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    val isBuiltIn: Boolean = false,
    val preAmpDb: Float = 0f,
    val bandGainsJson: String,
    val stereoWidth: Float = 1.0f,
    val crossfeedLevel: Float = 0f,
    val compressorEnabled: Boolean = false,
    val spatialProfile: SpatialProfile = SpatialProfile.FLAT,
)

object EqBandCodec {
    /** Standard 15-band ISO center frequencies (Hz) used by DynamicsProcessing & AutoEQ UI. */
    val BAND_FREQUENCIES_HZ: List<Int> = listOf(
        25, 40, 63, 100, 160, 250, 400, 630, 1000, 1600, 2500, 4000, 6300, 10000, 16000,
    )

    fun encode(gains: List<Float>): String {
        val normalized = List(BAND_FREQUENCIES_HZ.size) { index ->
            gains.getOrElse(index) { 0f }.coerceIn(-15f, 15f)
        }
        return Json.encodeToString(normalized)
    }

    fun decode(json: String): List<Float> = runCatching {
        val parsed = Json.decodeFromString<List<Float>>(json)
        List(BAND_FREQUENCIES_HZ.size) { index -> parsed.getOrElse(index) { 0f } }
    }.getOrElse { List(BAND_FREQUENCIES_HZ.size) { 0f } }
}

fun EqPresetEntity.decodedBandGains(): List<Float> = EqBandCodec.decode(bandGainsJson)
