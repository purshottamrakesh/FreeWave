package com.freewave.app.ui.downloads

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.freewave.app.playback.cache.DownloadFormatting
import com.freewave.app.playback.cache.OfflineDownloadEntry
import com.freewave.app.playback.cache.TrackDownloadState
import com.freewave.app.ui.theme.liquidGlass
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

data class AggregatedDownloadTelemetry(
    val activeCount: Int,
    val queuedCount: Int,
    val failedCount: Int,
    val bytesDownloaded: Long,
    val contentLength: Long,
    val totalSpeedBytesPerSec: Long,
    val progressFraction: Float,
    val isWaitingForNetwork: Boolean,
    val headlineTitle: String,
    val detailSummary: String,
)

fun aggregateDownloadTelemetry(entries: Collection<OfflineDownloadEntry>): AggregatedDownloadTelemetry? {
    val active = entries.filter { it.state == TrackDownloadState.DOWNLOADING }
    val queued = entries.filter { it.state == TrackDownloadState.QUEUED }
    val failed = entries.filter { it.state == TrackDownloadState.FAILED }
    if (active.isEmpty() && queued.isEmpty() && failed.isEmpty()) return null

    if (active.isNotEmpty()) {
        val bytesDown = active.sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
        val knownLen = if (active.all { it.contentLength > 0L }) active.sumOf { it.contentLength } else -1L
        val speed = active.sumOf { it.speedBytesPerSec.coerceAtLeast(0L) }
        val avgFrac = if (knownLen > 0L) {
            (bytesDown.toFloat() / knownLen.toFloat()).coerceIn(0f, 1f)
        } else {
            (active.map { it.percent }.average().toFloat() / 100f).coerceIn(0f, 1f)
        }
        val title = if (active.size == 1 && queued.isEmpty()) {
            active.first().title
        } else {
            "Downloading ${active.size} of ${active.size + queued.size}"
        }
        val detail = DownloadFormatting.formatProgressSummary(
            bytesDownloaded = bytesDown,
            contentLength = knownLen,
            speedBytesPerSec = speed,
            isWaitingForNetwork = false,
        )
        return AggregatedDownloadTelemetry(
            activeCount = active.size,
            queuedCount = queued.size,
            failedCount = failed.size,
            bytesDownloaded = bytesDown,
            contentLength = knownLen,
            totalSpeedBytesPerSec = speed,
            progressFraction = avgFrac,
            isWaitingForNetwork = false,
            headlineTitle = title,
            detailSummary = detail,
        )
    }

    if (queued.isNotEmpty()) {
        val bytesDown = queued.sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
        val knownLen = if (queued.all { it.contentLength > 0L }) queued.sumOf { it.contentLength } else -1L
        val waiting = queued.any { it.isWaitingForNetwork }
        val title = if (queued.size == 1) queued.first().title else "${queued.size} track(s) queued"
        val detail = DownloadFormatting.formatProgressSummary(
            bytesDownloaded = bytesDown,
            contentLength = knownLen,
            speedBytesPerSec = 0L,
            isWaitingForNetwork = waiting,
        )
        return AggregatedDownloadTelemetry(
            activeCount = 0,
            queuedCount = queued.size,
            failedCount = failed.size,
            bytesDownloaded = bytesDown,
            contentLength = knownLen,
            totalSpeedBytesPerSec = 0L,
            progressFraction = if (knownLen > 0L) (bytesDown.toFloat() / knownLen.toFloat()).coerceIn(0f, 1f) else 0f,
            isWaitingForNetwork = waiting,
            headlineTitle = title,
            detailSummary = detail,
        )
    }

    val title = if (failed.size == 1) failed.first().title else "${failed.size} download(s) paused"
    return AggregatedDownloadTelemetry(
        activeCount = 0,
        queuedCount = 0,
        failedCount = failed.size,
        bytesDownloaded = failed.sumOf { it.bytesDownloaded.coerceAtLeast(0L) },
        contentLength = -1L,
        totalSpeedBytesPerSec = 0L,
        progressFraction = 0f,
        isWaitingForNetwork = false,
        headlineTitle = title,
        detailSummary = "Tap Retry to resume offline download",
    )
}

/**
 * Animated circular download control showing live percentage sweep when downloading,
 * pulse/wait ring while queued, retry ring on failure, and completion badge when saved.
 */
@Composable
fun TrackDownloadRingButton(
    entry: OfflineDownloadEntry?,
    onDownload: () -> Unit,
    onRemoveOrCancel: () -> Unit,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    ringSize: Dp = 28.dp,
) {
    when (entry?.state) {
        TrackDownloadState.COMPLETED -> {
            IconButton(onClick = onRemoveOrCancel, modifier = modifier) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Saved Offline",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        TrackDownloadState.FAILED -> {
            IconButton(onClick = { (onRetry ?: onDownload)() }, modifier = modifier) {
                Box(
                    modifier = Modifier.size(ringSize),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularSweepRing(
                        progress = 0.25f,
                        indeterminate = false,
                        ringColor = MaterialTheme.colorScheme.error,
                        trackColor = MaterialTheme.colorScheme.error.copy(alpha = 0.2f),
                        strokeWidth = 2.4.dp,
                        size = ringSize,
                    )
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Retry Download",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        TrackDownloadState.DOWNLOADING, TrackDownloadState.QUEUED -> {
            val isQueued = entry.state == TrackDownloadState.QUEUED || entry.percent <= 0f
            val targetProgress = (entry.percent / 100f).coerceIn(0f, 1f)
            val animatedProgress by animateFloatAsState(
                targetValue = targetProgress,
                animationSpec = tween(durationMillis = 280),
                label = "track_dl_ring",
            )
            IconButton(onClick = onRemoveOrCancel, modifier = modifier) {
                Box(
                    modifier = Modifier.size(ringSize),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularSweepRing(
                        progress = animatedProgress,
                        indeterminate = isQueued,
                        ringColor = if (entry.isWaitingForNetwork) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
                        strokeWidth = 2.6.dp,
                        size = ringSize,
                    )
                    if (entry.state == TrackDownloadState.DOWNLOADING && entry.percent >= 1f) {
                        Text(
                            text = "${entry.percent.toInt().coerceIn(1, 99)}",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    } else if (entry.isWaitingForNetwork) {
                        Icon(
                            imageVector = Icons.Rounded.PauseCircleOutline,
                            contentDescription = "Waiting for network",
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(13.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel Download",
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
        else -> {
            IconButton(onClick = onDownload, modifier = modifier) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = "Download Offline",
                )
            }
        }
    }
}

@Composable
fun CircularSweepRing(
    progress: Float,
    indeterminate: Boolean,
    ringColor: Color,
    trackColor: Color,
    strokeWidth: Dp,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val spinTransition = rememberInfiniteTransition(label = "ring_spin")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring_angle",
    )

    Canvas(modifier = modifier.size(size)) {
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx),
        )
        val startAngle = if (indeterminate) spinAngle else -90f
        val sweep = if (indeterminate) 92f else (progress.coerceIn(0f, 1f) * 360f).coerceAtLeast(18f)
        drawArc(
            color = ringColor,
            startAngle = startAngle,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }
}

/**
 * Floating draggable Liquid Glass download status pill overlaying screens while offline
 * transfers run or await retry, keeping live MB/speed counters always a glance away.
 */
@Composable
fun FloatingDownloadPill(
    downloadsById: Map<String, OfflineDownloadEntry>,
    hazeState: HazeState?,
    bottomClearance: Dp,
    topClearance: Dp,
    onOpenDownloadsTab: () -> Unit,
    onCancelAllActive: () -> Unit,
    onRetryAllFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = remember(downloadsById) { aggregateDownloadTelemetry(downloadsById.values) }
    var expanded by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
    ) {
        val density = LocalDensity.current
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val edgeMarginPx = with(density) { 12.dp.toPx() }
        val topMinPx = with(density) { topClearance.toPx() } + edgeMarginPx
        val bottomMaxReservePx = with(density) { bottomClearance.toPx() } + edgeMarginPx

        var pillWidthPx by remember { mutableFloatStateOf(with(density) { 176.dp.toPx() }) }
        var pillHeightPx by remember { mutableFloatStateOf(with(density) { 52.dp.toPx() }) }
        var initializedPosition by remember { mutableStateOf(false) }
        var offsetX by remember { mutableFloatStateOf(0f) }
        var offsetY by remember { mutableFloatStateOf(0f) }

        val minX = edgeMarginPx
        val maxX = (maxWidthPx - pillWidthPx - edgeMarginPx).coerceAtLeast(minX)
        val maxY = (maxHeightPx - bottomMaxReservePx - pillHeightPx).coerceAtLeast(topMinPx)

        if (!initializedPosition && maxWidthPx > 0f && maxHeightPx > 0f) {
            offsetX = maxX
            offsetY = maxY
            initializedPosition = true
        }

        val clampedX = offsetX.coerceIn(minX, maxX)
        val clampedY = offsetY.coerceIn(topMinPx, maxY)

        AnimatedVisibility(
            visible = summary != null,
            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.9f),
            exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.9f),
            modifier = Modifier.offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) },
        ) {
            if (summary != null) {
                val animatedProgress by animateFloatAsState(
                    targetValue = summary.progressFraction,
                    animationSpec = tween(250),
                    label = "pill_progress",
                )
                val accentColor = when {
                    summary.failedCount > 0 && summary.activeCount == 0 && summary.queuedCount == 0 ->
                        MaterialTheme.colorScheme.error
                    summary.isWaitingForNetwork -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.primary
                }
                val shapeRadius = if (expanded) 22.dp else 999.dp

                Box(
                    modifier = Modifier
                        .onSizeChanged { sz ->
                            pillWidthPx = sz.width.toFloat()
                            pillHeightPx = sz.height.toFloat()
                        }
                        .pointerInput(maxWidthPx, maxHeightPx) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                offsetX = (offsetX + dragAmount.x).coerceIn(minX, maxX)
                                offsetY = (offsetY + dragAmount.y).coerceIn(topMinPx, maxY)
                            }
                        }
                        .liquidGlass(hazeState = hazeState, cornerRadius = shapeRadius, useRefraction = false)
                        .border(
                            width = 1.dp,
                            color = accentColor.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(shapeRadius),
                        )
                        .clickable { expanded = !expanded },
                ) {
                    if (!expanded) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(28.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularSweepRing(
                                    progress = animatedProgress,
                                    indeterminate = summary.activeCount == 0 && summary.queuedCount > 0,
                                    ringColor = accentColor,
                                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
                                    strokeWidth = 2.6.dp,
                                    size = 28.dp,
                                )
                                val badgeCount = (summary.activeCount + summary.queuedCount).takeIf { it > 0 }
                                    ?: summary.failedCount
                                Text(
                                    text = "$badgeCount",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            Column {
                                val topText = when {
                                    summary.activeCount > 0 -> DownloadFormatting.formatCompactBadge(
                                        bytesDownloaded = summary.bytesDownloaded,
                                        contentLength = summary.contentLength,
                                        speedBytesPerSec = summary.totalSpeedBytesPerSec,
                                    )
                                    summary.queuedCount > 0 -> if (summary.isWaitingForNetwork) "Waiting" else "Queued"
                                    else -> "Retry ${summary.failedCount}"
                                }
                                Text(
                                    text = topText,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                                if (summary.activeCount > 0 && summary.contentLength > 0L) {
                                    Text(
                                        text = "${DownloadFormatting.formatSizeNumberMb(summary.bytesDownloaded)}/${DownloadFormatting.formatSizeMb(summary.contentLength)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 9.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .widthIn(min = 236.dp, max = 288.dp)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier.size(32.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularSweepRing(
                                        progress = animatedProgress,
                                        indeterminate = summary.activeCount == 0 && summary.queuedCount > 0,
                                        ringColor = accentColor,
                                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
                                        strokeWidth = 3.dp,
                                        size = 32.dp,
                                    )
                                    if (summary.activeCount > 0) {
                                        Text(
                                            text = "${(animatedProgress * 100).roundToInt()}",
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = summary.headlineTitle,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = summary.detailSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(
                                    onClick = { expanded = false },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ExpandLess,
                                        contentDescription = "Collapse",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            if (summary.activeCount > 0 || summary.queuedCount > 0) {
                                if (summary.activeCount > 0 && summary.contentLength > 0L) {
                                    LinearProgressIndicator(
                                        progress = { animatedProgress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(3.dp),
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(3.dp),
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                if (summary.failedCount > 0) {
                                    TextButton(
                                        onClick = onRetryAllFailed,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    ) {
                                        Text("Retry", fontSize = 12.sp)
                                    }
                                }
                                if (summary.activeCount > 0 || summary.queuedCount > 0) {
                                    TextButton(
                                        onClick = onCancelAllActive,
                                        colors = ButtonDefaults.textButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    ) {
                                        Text("Cancel", fontSize = 12.sp)
                                    }
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                TextButton(
                                    onClick = {
                                        expanded = false
                                        onOpenDownloadsTab()
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                ) {
                                    Text("Downloads", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
