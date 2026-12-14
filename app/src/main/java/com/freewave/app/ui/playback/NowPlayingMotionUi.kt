package com.freewave.app.ui.playback

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.freewave.app.playback.dsp.AudioSpectrumSnapshot
import com.freewave.app.playback.parseCustomSleepDurationMs
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

fun formatPlaybackDuration(ms: Long): String {
    val totalSeconds = (ms / 1_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/**
 * Renders track album artwork when available, layered over an obsidian gradient & subtle
 * soundwave emblem with an animated neon rim pulse while [isPlaying] is active.
 */
@Composable
fun TrackArtworkBadge(
    artworkUri: String?,
    seedKey: String,
    isPlaying: Boolean,
    size: Dp,
    cornerRadius: Dp = 12.dp,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.tertiary
    val infiniteTransition = rememberInfiniteTransition(label = "artworkPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.78f,
        animationSpec = infiniteTransitionSpec(durationMs = 1_400),
        label = "rimGlow",
    )
    val borderAlpha by animateFloatAsState(
        targetValue = if (isPlaying) pulseAlpha else 0.22f,
        animationSpec = tween(durationMillis = 320),
        label = "rimAlphaState",
    )

    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF0A101D),
                        Color(0xFF152238),
                    ),
                ),
            )
            .border(
                width = if (isPlaying) 1.5.dp else 1.dp,
                color = accent.copy(alpha = borderAlpha),
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        ProceduralSoundwaveCanvas(
            seedKey = seedKey,
            accentColor = accent,
            secondaryColor = secondary,
            modifier = Modifier.fillMaxSize(),
        )
        if (!artworkUri.isNullOrBlank()) {
            AsyncImage(
                model = artworkUri,
                contentDescription = "Track artwork",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun ProceduralSoundwaveCanvas(
    seedKey: String,
    accentColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier,
) {
    val heights = remember(seedKey) { seededWaveEnvelope(seedKey, count = 7) }
    Canvas(modifier = modifier) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accentColor.copy(alpha = 0.34f), Color.Transparent),
                center = Offset(size.width * 0.5f, size.height * 0.5f),
                radius = size.minDimension * 0.65f,
            ),
        )
        val count = heights.size
        val gap = size.width * 0.055f
        val barWidth = (size.width * 0.58f - gap * (count - 1)) / count
        val startX = (size.width - (count * barWidth + (count - 1) * gap)) / 2f
        val centerY = size.height / 2f

        heights.forEachIndexed { idx, h ->
            val barHeight = (size.height * 0.52f) * h
            val left = startX + idx * (barWidth + gap)
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(accentColor, secondaryColor)),
                topLeft = Offset(left, centerY - barHeight / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

/**
 * Dynamic-Island style animated vertical spectrum equalizer bars shown next to active track metadata.
 */
@Composable
fun LiveSpectrumBars(
    isPlaying: Boolean,
    spectrum: AudioSpectrumSnapshot = AudioSpectrumSnapshot.SILENT,
    barCount: Int = 4,
    barColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "liveSpectrum")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = forwardWaveSpec(durationMs = 1_100),
        label = "spectrumPhase",
    )
    val playMix by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 300),
        label = "spectrumPlayMix",
    )

    Canvas(
        modifier = modifier.semantics {
            contentDescription = if (isPlaying) "Audio equalizer active" else "Audio equalizer paused"
        },
    ) {
        val spacing = size.width * 0.14f
        val barWidth = ((size.width - spacing * (barCount - 1)) / barCount).coerceAtLeast(2f)
        for (i in 0 until barCount) {
            val harmonic = 0.5f + 0.5f * sin(phase * (1.0f + i * 0.35f) + i * 1.4f)
            val liveEnergy = if (spectrum.isSignalPresent && spectrum.bands.isNotEmpty()) {
                val bandIdx = ((i * spectrum.bands.size) / barCount.coerceAtLeast(1))
                    .coerceIn(0, spectrum.bands.lastIndex)
                (spectrum.bands[bandIdx] * 0.78f + harmonic * 0.22f).coerceIn(0f, 1f)
            } else {
                harmonic
            }
            val fraction = (0.22f + 0.78f * liveEnergy * playMix).coerceIn(0.20f, 1f)
            val barHeight = size.height * fraction
            val left = i * (barWidth + spacing)
            drawRoundRect(
                color = if (isPlaying) barColor else barColor.copy(alpha = 0.45f),
                topLeft = Offset(left, size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

/**
 * Animated segmented pill-bar progress strip for the floating MiniPlayerBar, with a traveling
 * highlight wave sweeping smoothly over active bars during playback.
 */
@Composable
fun AnimatedSegmentedProgressStrip(
    progressFraction: Float,
    isPlaying: Boolean,
    spectrum: AudioSpectrumSnapshot = AudioSpectrumSnapshot.SILENT,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.tertiary,
    modifier: Modifier = Modifier,
) {
    val clampedProgress = progressFraction.coerceIn(0f, 1f)
    val infiniteTransition = rememberInfiniteTransition(label = "miniProgressWave")
    val shimmerSweep by infiniteTransition.animateFloat(
        initialValue = -0.15f,
        targetValue = 1.15f,
        animationSpec = forwardWaveSpec(durationMs = 2_100),
        label = "miniShimmer",
    )
    val activeMix by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "miniActiveMix",
    )

    Canvas(modifier = modifier) {
        val segments = 36
        val gap = 3.dp.toPx()
        val segWidth = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(2f)
        val centerY = size.height / 2f

        for (i in 0 until segments) {
            val pos = (i + 0.5f) / segments.toFloat()
            val isPlayed = pos <= clampedProgress || (i == 0 && clampedProgress > 0f)
            val liveBand = if (spectrum.isSignalPresent && spectrum.bands.isNotEmpty()) {
                spectrum.bands[(i * spectrum.bands.size) / segments]
            } else {
                0.45f + 0.55f * abs(sin(i * 0.72f))
            }
            val pulseDist = abs(pos - shimmerSweep)
            val pulseBoost = if (isPlayed) {
                activeMix * 0.42f * exp(-(pulseDist * pulseDist * 45f))
            } else {
                0f
            }
            val heightFrac = if (isPlayed) (0.50f + 0.50f * liveBand + pulseBoost).coerceIn(0.4f, 1f) else 0.32f
            val h = size.height * heightFrac
            val left = i * (segWidth + gap)
            val color = when {
                isPlayed && pulseBoost > 0.14f -> secondaryColor
                isPlayed -> accentColor.copy(alpha = 0.92f)
                else -> Color.White.copy(alpha = 0.16f)
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(left, centerY - h / 2f),
                size = Size(segWidth, h),
                cornerRadius = CornerRadius(segWidth / 2f, segWidth / 2f),
            )
        }
    }
}

/**
 * Interactive Dynamic-Island style animated waveform scrub bar replacing flat static sliders.
 * Supports tap-to-seek and smooth horizontal drag scrubbing with live floating timestamp preview.
 */
@Composable
fun AnimatedWaveformScrubber(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    seedKey: String,
    spectrum: AudioSpectrumSnapshot = AudioSpectrumSnapshot.SILENT,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val enabled = durationMs > 0L
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val playbackFraction = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val effectiveFraction = if (isDragging) dragFraction else playbackFraction

    val envelope = remember(seedKey) { seededWaveEnvelope(seedKey, count = 42) }
    val infiniteTransition = rememberInfiniteTransition(label = "waveformScrubber")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = forwardWaveSpec(durationMs = 1_650),
        label = "wavePhase",
    )
    val motionAmplitude by animateFloatAsState(
        targetValue = if (isPlaying && !isDragging) 1f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "motionAmp",
    )

    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val unplayed = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp),
            contentAlignment = Alignment.Center,
        ) {
            this@Column.AnimatedVisibility(
                visible = isDragging,
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(180)),
            ) {
                Surface(
                    color = Color(0xFF0A101E).copy(alpha = 0.94f),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.border(1.dp, primary.copy(alpha = 0.55f), CircleShape),
                ) {
                    Text(
                        text = formatPlaybackDuration((dragFraction * safeDuration).toLong()),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .semantics {
                    contentDescription = "Playback progress"
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = effectiveFraction,
                        range = 0f..1f,
                    )
                }
                .pointerInput(enabled, safeDuration) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        val tapFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeekTo((tapFraction * safeDuration).toLong())
                    }
                }
                .pointerInput(enabled, safeDuration) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            isDragging = true
                            dragFraction = (startOffset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            val targetMs = (dragFraction * safeDuration).toLong()
                            isDragging = false
                            onSeekTo(targetMs)
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                    )
                },
        ) {
            val count = envelope.size
            val gap = 3.5.dp.toPx()
            val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(3f)
            val centerY = size.height / 2f
            val playheadX = size.width * effectiveFraction

            for (i in 0 until count) {
                val centerFrac = (i + 0.5f) / count.toFloat()
                val barCenterX = i * (barWidth + gap) + barWidth / 2f
                val isPlayed = centerFrac <= effectiveFraction
                val liveBandBoost = if (isPlayed && spectrum.isSignalPresent && spectrum.bands.isNotEmpty()) {
                    val bandIdx = ((i * spectrum.bands.size) / count).coerceIn(0, spectrum.bands.lastIndex)
                    0.82f + 0.42f * spectrum.bands[bandIdx]
                } else {
                    1f
                }
                val ripple = if (isPlayed) {
                    (1f + motionAmplitude * 0.16f * sin(wavePhase - i * 0.42f)) * liveBandBoost
                } else {
                    1f
                }
                val nearPlayhead = abs(barCenterX - playheadX) < (barWidth * 2.2f)
                val focusLift = if (nearPlayhead && (isPlaying || isDragging)) 1.14f else 1f
                val barHeight = (size.height * 0.80f * envelope[i] * ripple * focusLift)
                    .coerceIn(6.dp.toPx(), size.height * 0.92f)
                val left = i * (barWidth + gap)

                if (isPlayed) {
                    drawRoundRect(
                        brush = Brush.verticalGradient(listOf(tertiary, primary)),
                        topLeft = Offset(left, centerY - barHeight / 2f),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                    )
                } else {
                    drawRoundRect(
                        color = unplayed,
                        topLeft = Offset(left, centerY - barHeight / 2f),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                    )
                }
            }

            // Crisp glowing playhead capsule
            val capsuleW = if (isDragging) 4.5.dp.toPx() else 3.5.dp.toPx()
            val clampedX = playheadX.coerceIn(capsuleW / 2f, size.width - capsuleW / 2f)
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(clampedX - capsuleW / 2f, 2.dp.toPx()),
                size = Size(capsuleW, size.height - 4.dp.toPx()),
                cornerRadius = CornerRadius(capsuleW / 2f, capsuleW / 2f),
            )
        }
    }
}

/**
 * Circular ring badge displaying remaining sleep timer progress and formatted countdown.
 */
@Composable
fun SleepTimerCountdownBadge(
    remainingMs: Long,
    totalDurationMs: Long?,
    modifier: Modifier = Modifier,
) {
    val total = (totalDurationMs ?: remainingMs).coerceAtLeast(1L)
    val sweepFraction = (remainingMs.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.40f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(modifier = Modifier.size(16.dp)) {
            val stroke = 2.5.dp.toPx()
            drawArc(
                color = track,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = 360f * sweepFraction,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Text(
            text = formatPlaybackDuration(remainingMs),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = accent,
        )
    }
}

/**
 * Modal dialog letting users configure any custom Sleep Timer in minutes & seconds,
 * add quick increments, or target the remaining duration of the active track.
 */
@Composable
fun CustomSleepTimerDialog(
    remainingTrackMs: Long,
    onDismiss: () -> Unit,
    onConfirmDurationMs: (Long) -> Unit,
) {
    var minutesText by remember { mutableStateOf("10") }
    var secondsText by remember { mutableStateOf("0") }
    val parsedMs = parseCustomSleepDurationMs(minutesText, secondsText)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0B111E),
        title = {
            Text(
                text = "Custom Sleep Timer",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Set any custom countdown before audio gently fades out and pauses.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = minutesText,
                        onValueChange = { input ->
                            if (input.length <= 4 && input.all(Char::isDigit)) {
                                minutesText = input
                            }
                        },
                        label = { Text("Minutes") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = secondsText,
                        onValueChange = { input ->
                            if (input.length <= 2 && input.all(Char::isDigit)) {
                                secondsText = input
                            }
                        },
                        label = { Text("Seconds") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }

                val addSeconds: (Long) -> Unit = { delta ->
                    val nextTotal = ((parsedMs ?: 0L) / 1_000L) + delta
                    minutesText = (nextTotal / 60L).toString()
                    secondsText = (nextTotal % 60L).toString()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AssistChip(onClick = { addSeconds(60L) }, label = { Text("+1m") })
                    AssistChip(onClick = { addSeconds(300L) }, label = { Text("+5m") })
                    if (remainingTrackMs > 1_000L) {
                        AssistChip(
                            onClick = {
                                val secs = (remainingTrackMs / 1_000L).coerceAtLeast(1L)
                                minutesText = (secs / 60L).toString()
                                secondsText = (secs % 60L).toString()
                            },
                            label = { Text("Track End") },
                        )
                    }
                }

                Text(
                    text = parsedMs?.let {
                        "Fades out and pauses in ${formatPlaybackDuration(it)}"
                    } ?: "Enter at least 1 second.",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (parsedMs != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
        },
        confirmButton = {
            Button(
                enabled = parsedMs != null,
                onClick = {
                    parsedMs?.let {
                        onConfirmDurationMs(it)
                        onDismiss()
                    }
                },
            ) {
                Text("Start Timer")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

private fun seededWaveEnvelope(seedKey: String, count: Int): List<Float> {
    val hash = seedKey.hashCode()
    return List(count) { idx ->
        val norm = idx.toFloat() / (count - 1).coerceAtLeast(1).toFloat()
        val a = abs(sin((norm * 6.5f) + (hash and 0xFF) * 0.05f))
        val b = abs(sin((norm * 13.0f) + ((hash shr 8) and 0xFF) * 0.07f))
        (0.28f + 0.50f * a + 0.22f * b).coerceIn(0.25f, 1.0f)
    }
}

private fun infiniteTransitionSpec(durationMs: Int) = infiniteRepeatable<Float>(
    animation = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
    repeatMode = AnimRepeatMode.Reverse,
)

private fun forwardWaveSpec(durationMs: Int) = infiniteRepeatable<Float>(
    animation = tween(durationMillis = durationMs, easing = LinearEasing),
    repeatMode = AnimRepeatMode.Restart,
)
