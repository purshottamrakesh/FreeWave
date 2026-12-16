package com.freewave.app.playback.source

import com.freewave.app.data.preferences.StreamingQuality
import java.net.URI

data class AudioStreamCandidate(
    val url: String,
    val bitrateKbps: Int,
    val mimeType: String,
    val itag: Int? = null,
    val loudnessDb: Float? = null,
    val expiresAtMs: Long? = null,
    val sourceLabel: String = "",
    val requestHeaders: Map<String, String> = emptyMap(),
)

/**
 * Selects the optimal audio stream for FreeWave's user quality preference while favoring
 * natively accelerated codecs (`opus` / `aac`) handled cleanly by Media3 ExoPlayer.
 */
object StreamFormatSelector {

    private const val LOW_QUALITY_CAP_KBPS = 96
    private const val AUTO_TARGET_MIN_KBPS = 96
    private const val AUTO_TARGET_MAX_KBPS = 192
    private const val EXPIRY_SAFETY_MARGIN_MS = 10 * 60 * 1000L
    private const val DEFAULT_FALLBACK_TTL_MS = 4 * 60 * 60 * 1000L

    fun selectBest(
        candidates: List<AudioStreamCandidate>,
        quality: StreamingQuality,
    ): AudioStreamCandidate? {
        val valid = candidates.filter { it.url.isNotBlank() }
        if (valid.isEmpty()) return null

        return when (quality) {
            StreamingQuality.HIGH -> valid.maxWithOrNull(
                compareBy<AudioStreamCandidate> { isAudioCodecSupported(it.mimeType) }
                    .thenBy { it.bitrateKbps }
                    .thenBy { codecPriority(it.mimeType) },
            )

            StreamingQuality.LOW -> {
                val underCap = valid.filter { it.bitrateKbps in 1..LOW_QUALITY_CAP_KBPS }
                val pool = underCap.ifEmpty { valid }
                if (underCap.isNotEmpty()) {
                    pool.maxWithOrNull(
                        compareBy<AudioStreamCandidate> { isAudioCodecSupported(it.mimeType) }
                            .thenBy { it.bitrateKbps }
                            .thenBy { codecPriority(it.mimeType) },
                    )
                } else {
                    pool.minWithOrNull(
                        compareBy<AudioStreamCandidate> { !isAudioCodecSupported(it.mimeType) }
                            .thenBy { it.bitrateKbps.takeIf { bps -> bps > 0 } ?: Int.MAX_VALUE }
                            .thenByDescending { codecPriority(it.mimeType) },
                    )
                }
            }

            StreamingQuality.AUTO -> {
                val sweetSpot = valid.filter { it.bitrateKbps in AUTO_TARGET_MIN_KBPS..AUTO_TARGET_MAX_KBPS }
                val pool = sweetSpot.ifEmpty { valid }
                pool.maxWithOrNull(
                    compareBy<AudioStreamCandidate> { isAudioCodecSupported(it.mimeType) }
                        .thenBy { codecPriority(it.mimeType) }
                        .thenBy { it.bitrateKbps },
                )
            }
        }
    }

    fun computeExpirationMs(
        url: String,
        explicitExpiresAtMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val parsed = explicitExpiresAtMs ?: extractExpireEpochMs(url)
        return if (parsed != null && parsed > nowMs) {
            (parsed - EXPIRY_SAFETY_MARGIN_MS).coerceAtLeast(nowMs + 60_000L)
        } else {
            nowMs + DEFAULT_FALLBACK_TTL_MS
        }
    }

    fun extractExpireEpochMs(url: String): Long? = runCatching {
        val query = URI(url).rawQuery ?: return null
        val expireParam = query.split('&')
            .firstOrNull { it.startsWith("expire=") }
            ?.substringAfter("expire=")
            ?.toLongOrNull()
        expireParam?.times(1000L)
    }.getOrNull()

    private fun isAudioCodecSupported(mimeType: String): Boolean {
        val lower = mimeType.lowercase()
        return lower.contains("audio/") ||
            lower.contains("opus") ||
            lower.contains("mp4a") ||
            lower.contains("webm") ||
            lower.contains("mp4")
    }

    private fun codecPriority(mimeType: String): Int {
        val lower = mimeType.lowercase()
        return when {
            lower.contains("opus") || lower.contains("webm") -> 3
            lower.contains("mp4a") || lower.contains("mp4") || lower.contains("aac") -> 2
            else -> 1
        }
    }
}
