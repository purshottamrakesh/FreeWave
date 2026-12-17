package com.freewave.app.playback.cache

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Tracks smoothed exponential moving average (EMA) transfer speeds per download ID so circular
 * progress rings, floating pills, and system notifications stay smooth instead of jittering.
 */
class DownloadSpeedTracker {
    private data class Sample(
        val lastBytes: Long,
        val lastTimestampMs: Long,
        val emaBytesPerSec: Double,
    )

    private val samples = ConcurrentHashMap<String, Sample>()

    fun recordSample(
        contentId: String,
        state: TrackDownloadState,
        bytesDownloaded: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        if (state != TrackDownloadState.DOWNLOADING) {
            samples.remove(contentId)
            return 0L
        }
        val safeBytes = bytesDownloaded.coerceAtLeast(0L)
        val prev = samples[contentId]
        if (prev == null) {
            samples[contentId] = Sample(
                lastBytes = safeBytes,
                lastTimestampMs = nowMs,
                emaBytesPerSec = 0.0,
            )
            return 0L
        }

        val deltaMs = nowMs - prev.lastTimestampMs
        if (deltaMs < MIN_SAMPLE_WINDOW_MS) {
            return prev.emaBytesPerSec.toLong().coerceAtLeast(0L)
        }

        val deltaBytes = safeBytes - prev.lastBytes
        val nextEma = when {
            deltaBytes > 0L -> {
                val instantBps = (deltaBytes * 1000.0) / deltaMs
                if (prev.emaBytesPerSec <= 0.0) {
                    instantBps
                } else {
                    prev.emaBytesPerSec * (1.0 - EMA_ALPHA) + instantBps * EMA_ALPHA
                }
            }
            deltaBytes == 0L && deltaMs >= STALL_DECAY_MS -> prev.emaBytesPerSec * 0.45
            deltaBytes < 0L -> 0.0 // restart / reset download
            else -> return prev.emaBytesPerSec.toLong().coerceAtLeast(0L)
        }

        samples[contentId] = Sample(
            lastBytes = safeBytes,
            lastTimestampMs = nowMs,
            emaBytesPerSec = nextEma,
        )
        return nextEma.toLong().coerceAtLeast(0L)
    }

    fun clear(contentId: String) {
        samples.remove(contentId)
    }

    fun clearAll() {
        samples.clear()
    }

    companion object {
        private const val EMA_ALPHA = 0.35
        private const val MIN_SAMPLE_WINDOW_MS = 120L
        private const val STALL_DECAY_MS = 2_500L
    }
}

object DownloadFormatting {
    private const val BYTES_PER_KB = 1024.0
    private const val BYTES_PER_MB = 1024.0 * 1024.0
    private const val SPEED_MB_THRESHOLD = 102_400L // 0.1 MB/s

    fun formatSizeMb(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return String.format(Locale.US, "%.1f MB", safe / BYTES_PER_MB)
    }

    fun formatSizeNumberMb(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return String.format(Locale.US, "%.1f", safe / BYTES_PER_MB)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        return if (bytesPerSec >= SPEED_MB_THRESHOLD) {
            String.format(Locale.US, "%.1f MB/s", bytesPerSec / BYTES_PER_MB)
        } else {
            val kbps = (bytesPerSec / BYTES_PER_KB).roundToInt().coerceAtLeast(1)
            "$kbps KB/s"
        }
    }

    fun formatProgressSummary(
        bytesDownloaded: Long,
        contentLength: Long,
        speedBytesPerSec: Long,
        isWaitingForNetwork: Boolean = false,
    ): String {
        if (isWaitingForNetwork) {
            return if (bytesDownloaded > 0L) {
                "${formatSizeMb(bytesDownloaded)} saved • Waiting for network"
            } else {
                "Waiting for network..."
            }
        }
        val sizePart = if (contentLength > 0L) {
            "${formatSizeNumberMb(bytesDownloaded)} / ${formatSizeMb(contentLength)}"
        } else {
            formatSizeMb(bytesDownloaded)
        }
        val speedPart = formatSpeed(speedBytesPerSec)
        return if (speedPart.isNotBlank()) {
            "$sizePart • $speedPart"
        } else {
            sizePart
        }
    }

    fun formatCompactBadge(
        bytesDownloaded: Long,
        contentLength: Long,
        speedBytesPerSec: Long,
    ): String {
        val speed = formatSpeed(speedBytesPerSec)
        if (speed.isNotBlank()) return speed
        return if (contentLength > 0L) {
            "${formatSizeNumberMb(bytesDownloaded)}/${formatSizeMb(contentLength)}"
        } else {
            formatSizeMb(bytesDownloaded)
        }
    }
}

data class DownloadNotificationItemSnapshot(
    val contentId: String,
    val title: String,
    val artist: String,
    val state: TrackDownloadState,
    val percent: Float,
    val bytesDownloaded: Long,
    val contentLength: Long,
)

data class DownloadNotificationSummary(
    val title: String,
    val text: String,
    val detailLines: List<String>,
    val progressPercent: Int,
    val indeterminate: Boolean,
    val hasActive: Boolean,
    val hasQueuedOrWaiting: Boolean,
    val hasFailed: Boolean,
    val totalSpeedBytesPerSec: Long,
)

fun summarizeDownloadsForNotification(
    items: List<DownloadNotificationItemSnapshot>,
    notMetRequirements: Int,
    speedTracker: DownloadSpeedTracker,
    nowMs: Long = System.currentTimeMillis(),
): DownloadNotificationSummary {
    val active = items.filter { it.state == TrackDownloadState.DOWNLOADING }
    val queued = items.filter { it.state == TrackDownloadState.QUEUED }
    val failed = items.filter { it.state == TrackDownloadState.FAILED }

    val speedById = items.associate { item ->
        item.contentId to speedTracker.recordSample(
            contentId = item.contentId,
            state = item.state,
            bytesDownloaded = item.bytesDownloaded,
            nowMs = nowMs,
        )
    }

    if (active.isNotEmpty()) {
        val downloadedBytes = active.sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
        val knownTotalBytes = if (active.all { it.contentLength > 0L }) {
            active.sumOf { it.contentLength }
        } else {
            -1L
        }
        val totalSpeedBps = active.sumOf { speedById[it.contentId] ?: 0L }
        val avgPercent = if (knownTotalBytes > 0L) {
            ((downloadedBytes.toDouble() / knownTotalBytes.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
        } else {
            val validPcts = active.mapNotNull { it.percent.takeIf { p -> p >= 0f } }
            if (validPcts.isNotEmpty()) validPcts.average().roundToInt().coerceIn(0, 100) else 0
        }
        val indeterminate = knownTotalBytes <= 0L && downloadedBytes <= 0L
        val title = if (active.size == 1 && queued.isEmpty()) {
            "Downloading ${active.first().title}"
        } else {
            val queuedSuffix = if (queued.isNotEmpty()) " (+${queued.size} queued)" else ""
            "Downloading ${active.size} track(s)$queuedSuffix"
        }
        val text = DownloadFormatting.formatProgressSummary(
            bytesDownloaded = downloadedBytes,
            contentLength = knownTotalBytes,
            speedBytesPerSec = totalSpeedBps,
            isWaitingForNetwork = false,
        )
        val details = active.take(3).map { item ->
            val summary = DownloadFormatting.formatProgressSummary(
                bytesDownloaded = item.bytesDownloaded,
                contentLength = item.contentLength,
                speedBytesPerSec = speedById[item.contentId] ?: 0L,
            )
            "${item.title} — $summary"
        }
        return DownloadNotificationSummary(
            title = title,
            text = text,
            detailLines = details,
            progressPercent = avgPercent,
            indeterminate = indeterminate,
            hasActive = true,
            hasQueuedOrWaiting = queued.isNotEmpty(),
            hasFailed = failed.isNotEmpty(),
            totalSpeedBytesPerSec = totalSpeedBps,
        )
    }

    if (queued.isNotEmpty() || notMetRequirements != 0) {
        val totalSavedBytes = queued.sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
        val knownTotal = if (queued.isNotEmpty() && queued.all { it.contentLength > 0L }) {
            queued.sumOf { it.contentLength }
        } else {
            -1L
        }
        val waitingTitle = when {
            notMetRequirements != 0 -> "Waiting for network (${queued.size.coerceAtLeast(1)} queued)"
            queued.size == 1 -> "Waiting: ${queued.first().title}"
            else -> "Queued ${queued.size} track(s)"
        }
        val waitingText = DownloadFormatting.formatProgressSummary(
            bytesDownloaded = totalSavedBytes,
            contentLength = knownTotal,
            speedBytesPerSec = 0L,
            isWaitingForNetwork = true,
        )
        return DownloadNotificationSummary(
            title = waitingTitle,
            text = waitingText,
            detailLines = queued.take(3).map { it.title },
            progressPercent = if (knownTotal > 0L) {
                ((totalSavedBytes * 100.0) / knownTotal).roundToInt().coerceIn(0, 100)
            } else {
                0
            },
            indeterminate = totalSavedBytes <= 0L,
            hasActive = false,
            hasQueuedOrWaiting = true,
            hasFailed = failed.isNotEmpty(),
            totalSpeedBytesPerSec = 0L,
        )
    }

    if (failed.isNotEmpty()) {
        return DownloadNotificationSummary(
            title = if (failed.size == 1) {
                "Paused: ${failed.first().title}"
            } else {
                "${failed.size} download(s) paused"
            },
            text = "Tap Retry to resume high-quality offline download",
            detailLines = failed.take(3).map { it.title },
            progressPercent = 0,
            indeterminate = false,
            hasActive = false,
            hasQueuedOrWaiting = false,
            hasFailed = true,
            totalSpeedBytesPerSec = 0L,
        )
    }

    return DownloadNotificationSummary(
        title = "Offline downloads up to date",
        text = "Saved at highest quality in Music/FreeWave",
        detailLines = emptyList(),
        progressPercent = 100,
        indeterminate = false,
        hasActive = false,
        hasQueuedOrWaiting = false,
        hasFailed = false,
        totalSpeedBytesPerSec = 0L,
    )
}
