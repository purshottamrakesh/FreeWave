package com.freewave.app.playback.dsp

import com.freewave.app.data.local.entity.EqBandCodec
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.local.entity.SpatialProfile
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class ParsedAutoEqProfile(
    val name: String,
    val preAmpDb: Float,
    val bandGains: List<Float>,
    val sourceFormat: String,
) {
    fun toEntity(idSeed: String = name): EqPresetEntity {
        val digest = MessageDigest.getInstance("SHA-1").digest(idSeed.toByteArray())
        val shortHash = digest.joinToString("") { "%02x".format(it) }.take(12)
        return EqPresetEntity(
            id = "autoeq:$shortHash",
            name = name,
            isBuiltIn = false,
            preAmpDb = preAmpDb.coerceIn(-15f, 15f),
            bandGainsJson = EqBandCodec.encode(bandGains),
            stereoWidth = 1.0f,
            crossfeedLevel = 0.0f,
            compressorEnabled = false,
            spatialProfile = SpatialProfile.CUSTOM,
        )
    }
}

/**
 * Parses AutoEQ `.txt` headphone correction profiles in either:
 * 1. `GraphicEQ: <freq> <gain>; ...` format (log-interpolated onto FreeWave's 15 ISO bands)
 * 2. Parametric EqualizerAPO format (`Preamp: X dB` + `Filter N: ON PK|LS|HS Fc <hz> Hz Gain <db> dB Q <q>`)
 *    evaluated via digital biquad transfer function magnitude at each ISO center frequency.
 */
object AutoEqParser {

    private val PREAMP_REGEX = Regex("""Preamp:\s*([+-]?\d+(?:\.\d+)?)\s*dB""", RegexOption.IGNORE_CASE)
    private val FILTER_REGEX = Regex(
        """Filter\s+\d+:\s*ON\s+(PK|PEQ|LS|LSC|HS|HSC)\s+Fc\s+(\d+(?:\.\d+)?)\s*(?:Hz)?\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*(?:dB)?(?:\s+Q\s+(\d+(?:\.\d+)?))?""",
        RegexOption.IGNORE_CASE,
    )

    private data class ParametricFilter(
        val type: String,
        val fcHz: Double,
        val gainDb: Double,
        val q: Double,
    )

    fun parse(profileName: String, content: String): Result<ParsedAutoEqProfile> {
        val cleanName = profileName
            .substringBeforeLast('.')
            .replace('_', ' ')
            .trim()
            .ifBlank { "AutoEQ Profile" }

        val explicitPreamp = PREAMP_REGEX.find(content)
            ?.groupValues
            ?.getOrNull(1)
            ?.toFloatOrNull()

        // 1. Check GraphicEQ format first
        val graphicLine = content.lineSequence()
            .firstOrNull { it.trimStart().startsWith("GraphicEQ:", ignoreCase = true) }
        if (graphicLine != null) {
            val rawPairs = graphicLine.substringAfter(':', "")
                .split(';')
                .mapNotNull { token ->
                    val parts = token.trim().split(Regex("""\s+"""))
                    if (parts.size < 2) return@mapNotNull null
                    val freq = parts[0].toDoubleOrNull() ?: return@mapNotNull null
                    val gain = parts[1].toFloatOrNull() ?: return@mapNotNull null
                    if (freq > 0.0) freq to gain else null
                }
                .sortedBy { it.first }

            if (rawPairs.isNotEmpty()) {
                val mapped = EqBandCodec.BAND_FREQUENCIES_HZ.map { targetHz ->
                    interpolateLogFrequency(rawPairs, targetHz.toDouble()).coerceIn(-15f, 15f)
                }
                val safePreamp = explicitPreamp ?: -(mapped.maxOrNull()?.coerceAtLeast(0f) ?: 0f).coerceAtMost(12f)
                return Result.success(
                    ParsedAutoEqProfile(
                        name = cleanName,
                        preAmpDb = safePreamp.coerceIn(-15f, 15f),
                        bandGains = mapped,
                        sourceFormat = "GraphicEQ",
                    ),
                )
            }
        }

        // 2. Try EqualizerAPO Parametric Filter format
        val filters = content.lineSequence().mapNotNull { line ->
            val match = FILTER_REGEX.find(line.trim()) ?: return@mapNotNull null
            val type = match.groupValues[1].uppercase()
            val fc = match.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
            val gain = match.groupValues[3].toDoubleOrNull() ?: return@mapNotNull null
            val defaultQ = if (type.startsWith("L") || type.startsWith("H")) 0.707 else 1.414
            val q = match.groupValues.getOrNull(4)?.toDoubleOrNull()?.coerceIn(0.1, 20.0) ?: defaultQ
            ParametricFilter(type, fc.coerceIn(10.0, 22_000.0), gain, q)
        }.toList()

        if (filters.isNotEmpty()) {
            val mapped = EqBandCodec.BAND_FREQUENCIES_HZ.map { freqHz ->
                val summedDb = filters.sumOf { filter ->
                    evaluateBiquadResponseDb(filter, freqHz.toDouble())
                }
                summedDb.toFloat().coerceIn(-15f, 15f)
            }
            val safePreamp = explicitPreamp ?: -(mapped.maxOrNull()?.coerceAtLeast(0f) ?: 0f).coerceAtMost(12f)
            return Result.success(
                ParsedAutoEqProfile(
                    name = cleanName,
                    preAmpDb = safePreamp.coerceIn(-15f, 15f),
                    bandGains = mapped,
                    sourceFormat = "ParametricEQ",
                ),
            )
        }

        return Result.failure(
            IllegalArgumentException("No valid AutoEQ GraphicEQ or Parametric Filter lines found"),
        )
    }

    private fun interpolateLogFrequency(points: List<Pair<Double, Float>>, targetHz: Double): Float {
        if (targetHz <= points.first().first) return points.first().second
        if (targetHz >= points.last().first) return points.last().second

        val logTarget = ln(targetHz)
        for (i in 0 until points.lastIndex) {
            val (f0, g0) = points[i]
            val (f1, g1) = points[i + 1]
            if (targetHz >= f0 && targetHz <= f1) {
                val log0 = ln(f0)
                val log1 = ln(f1)
                val t = if (log1 > log0) ((logTarget - log0) / (log1 - log0)).toFloat() else 0f
                return g0 + (g1 - g0) * t
            }
        }
        return 0f
    }

    /**
     * Evaluates Audio EQ Cookbook biquad magnitude response (dB) at [freqHz] for fs = 48 kHz.
     */
    private fun evaluateBiquadResponseDb(filter: ParametricFilter, freqHz: Double): Double {
        if (filter.gainDb == 0.0) return 0.0
        val fs = 48_000.0
        val w0 = 2.0 * PI * filter.fcHz / fs
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val a = 10.0.pow(filter.gainDb / 40.0)
        val alpha = sinW0 / (2.0 * filter.q)

        val b0: Double
        val b1: Double
        val b2: Double
        val a0: Double
        val a1: Double
        val a2: Double

        when {
            filter.type == "LS" || filter.type == "LSC" -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            filter.type == "HS" || filter.type == "HSC" -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            else -> { // PK / PEQ
                b0 = 1.0 + alpha * a
                b1 = -2.0 * cosW0
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha / a
            }
        }

        val wEval = 2.0 * PI * freqHz / fs
        val cosW = cos(wEval)
        val sinW = sin(wEval)
        val cos2W = cos(2.0 * wEval)
        val sin2W = sin(2.0 * wEval)

        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = a0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)

        val magSq = ((numRe * numRe + numIm * numIm) / (denRe * denRe + denIm * denIm).coerceAtLeast(1e-12))
            .coerceAtLeast(1e-12)
        return 10.0 * log10(magSq)
    }
}
