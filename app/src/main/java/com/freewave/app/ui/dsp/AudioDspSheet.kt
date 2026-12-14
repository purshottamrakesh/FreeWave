package com.freewave.app.ui.dsp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SpatialAudio
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freewave.app.data.local.entity.EqBandCodec
import com.freewave.app.playback.dsp.AudioDspUiState
import com.freewave.app.playback.dsp.AudioSpectrumSnapshot
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Interactive Audio DSP & Frequency Switcher sheet housing:
 * - One-tap sound profile switcher pills + AutoEQ `.txt` importer
 * - Draggable 15-band ISO graphic equalizer backed by live PCM spectrum bars
 * - Mid-Side Stereo Width & Binaural Crossfeed sliders + API 33+ System Spatializer badge
 * - Media3 engine hooks (3-Band Compressor/Limiter, Skip Silence, Crossfade 0–12s, ReplayGain)
 */
@Composable
fun AudioDspSheetContent(
    dspState: AudioDspUiState,
    spectrum: AudioSpectrumSnapshot,
    onSelectPreset: (String) -> Unit,
    onUpdateBand: (Int, Float) -> Unit,
    onUpdatePreAmp: (Float) -> Unit,
    onUpdateSpatialParams: (Float, Float) -> Unit,
    onCommitChanges: () -> Unit,
    onSetCompressorEnabled: (Boolean) -> Unit,
    onSavePresetAs: (String) -> Unit,
    onDeleteCustomPreset: (String) -> Unit,
    onResetToFlat: () -> Unit,
    onImportAutoEq: () -> Unit,
    onDismissBanner: () -> Unit,
    onSetSkipSilence: (Boolean) -> Unit,
    onSetCrossfadeMs: (Int) -> Unit,
    onSetReplayGain: (Boolean, Float) -> Unit,
) {
    var showSaveDialog by remember { mutableStateOf(false) }
    var activeEditBand by remember { mutableStateOf<Int?>(null) }
    val preset = dspState.effectivePreset
    val prefs = dspState.preferences

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header + quick actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
                Column {
                    Text(
                        text = "Audio DSP & Spatializer",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = { showSaveDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = "Save Preset")
                }
                IconButton(onClick = onResetToFlat) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset Flat")
                }
            }
        }

        // Hardware/DSP status badges
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                AssistChip(
                    onClick = onImportAutoEq,
                    leadingIcon = {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("Import AutoEQ .txt") },
                )
            }
            item {
                val label = if (dspState.dynamicsStatus.dynamicsSupported) {
                    "15-Band Dynamics Active"
                } else {
                    "Software M/S DSP Fallback"
                }
                DspStatusPill(
                    icon = Icons.Rounded.AutoAwesome,
                    text = label,
                    highlighted = dspState.dynamicsStatus.dynamicsSupported,
                )
            }
            item {
                val spat = dspState.spatializerStatus
                val spatText = when {
                    spat.isAvailable && spat.isEnabled -> "System Spatializer On"
                    spat.isAvailable -> "System Spatializer Ready"
                    else -> spat.immersiveLevelLabel
                }
                DspStatusPill(
                    icon = Icons.Rounded.SpatialAudio,
                    text = spatText,
                    highlighted = spat.isAvailable && spat.isEnabled,
                )
            }
        }

        dspState.statusBanner?.let { msg ->
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismissBanner, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Profile Switcher Carousel
        Text(
            text = "Sound Profiles",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(dspState.allPresets, key = { it.id }) { item ->
                val isSelected = item.id == preset.id
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectPreset(item.id) },
                    label = { Text(item.name) },
                    trailingIcon = if (!item.isBuiltIn && item.id != "custom_eq_user") {
                        {
                            IconButton(
                                onClick = { onDeleteCustomPreset(item.id) },
                                modifier = Modifier.size(18.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Delete ${item.name}",
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }

        // Interactive 15-Band EQ Curve + Live Spectrum
        Surface(
            color = Color(0xFF0A0F1B),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp)),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "15-Band Parametric Curve",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val readout = activeEditBand?.let { idx ->
                        val freq = formatFreqHz(EqBandCodec.BAND_FREQUENCIES_HZ[idx])
                        val gain = dspState.bandGains.getOrElse(idx) { 0f }
                        String.format(Locale.US, "%s: %+.1f dB", freq, gain)
                    } ?: String.format(Locale.US, "Pre-Amp %+.1f dB", preset.preAmpDb)
                    Text(
                        text = readout,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                InteractiveEqCurveCanvas(
                    bandGains = dspState.bandGains,
                    spectrum = spectrum,
                    activeBand = activeEditBand,
                    onActiveBandChanged = { activeEditBand = it },
                    onBandGainDragged = onUpdateBand,
                    onGestureFinished = {
                        activeEditBand = null
                        onCommitChanges()
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    listOf("25", "63", "160", "400", "1k", "2.5k", "6.3k", "16k").forEach { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                        )
                    }
                }
            }
        }

        // Pre-Amp & Limiter / 3-Band MBC Dynamics
        DspCardSurface {
            DspLabeledSlider(
                title = "Pre-Amp Gain",
                valueText = String.format(Locale.US, "%+.1f dB", preset.preAmpDb),
                value = preset.preAmpDb,
                valueRange = -15f..15f,
                onValueChange = onUpdatePreAmp,
                onValueChangeFinished = onCommitChanges,
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DspToggleRow(
                title = "3-Band Dynamic Compressor (MBC)",
                subtitle = "Soft-knee low/mid/high dynamics + Output Limiter (-1.5 dBFS)",
                checked = preset.compressorEnabled,
                onCheckedChange = onSetCompressorEnabled,
            )
        }

        // Mid-Side Spatial Engine
        DspCardSurface {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Headphones,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Mid-Side Spatial Engine (2-Ch Stereo PCM)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            DspLabeledSlider(
                title = "Stereo Width (0% Mono • 100% Natural • 165% Wide)",
                valueText = "${(preset.stereoWidth * 100f).roundToInt()}%",
                value = preset.stereoWidth,
                valueRange = 0f..1.65f,
                onValueChange = { width -> onUpdateSpatialParams(width, preset.crossfeedLevel) },
                onValueChangeFinished = onCommitChanges,
            )
            DspLabeledSlider(
                title = "Binaural Crossfeed & Room Depth",
                valueText = "${(preset.crossfeedLevel * 100f).roundToInt()}%",
                value = preset.crossfeedLevel,
                valueRange = 0f..0.85f,
                onValueChange = { cross -> onUpdateSpatialParams(preset.stereoWidth, cross) },
                onValueChangeFinished = onCommitChanges,
            )
        }

        // Playback Audio Hooks (Skip Silence, Crossfade, ReplayGain)
        DspCardSurface {
            Text(
                text = "Media3 Audio Engine Hooks",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            DspToggleRow(
                title = "Skip Silence",
                subtitle = "Trim quiet gaps with Media3 SilenceSkippingAudioProcessor",
                checked = prefs.skipSilence,
                onCheckedChange = onSetSkipSilence,
            )
            DspLabeledSlider(
                title = "Track Crossfade Ramp",
                valueText = if (prefs.crossfadeMs == 0) "Off" else String.format(Locale.US, "%.1fs", prefs.crossfadeMs / 1_000f),
                value = prefs.crossfadeMs.toFloat(),
                valueRange = 0f..12_000f,
                steps = 23,
                onValueChange = { raw ->
                    val snapped = ((raw / 500f).roundToInt() * 500).coerceIn(0, 12_000)
                    onSetCrossfadeMs(snapped)
                },
                onValueChangeFinished = {},
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DspToggleRow(
                title = "ReplayGain / LUFS Normalization",
                subtitle = "Balances volume loudness across tracks cleanly",
                checked = prefs.replayGainEnabled,
                onCheckedChange = { enabled -> onSetReplayGain(enabled, prefs.replayGainTargetLufs) },
            )
            if (prefs.replayGainEnabled) {
                DspLabeledSlider(
                    title = "Target Loudness",
                    valueText = String.format(Locale.US, "%.0f LUFS", prefs.replayGainTargetLufs),
                    value = prefs.replayGainTargetLufs,
                    valueRange = -20f..-8f,
                    steps = 11,
                    onValueChange = { target ->
                        onSetReplayGain(true, target.roundToInt().toFloat())
                    },
                    onValueChangeFinished = {},
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
    }

    if (showSaveDialog) {
        SavePresetDialog(
            onDismiss = { showSaveDialog = false },
            onSave = { name ->
                onSavePresetAs(name)
                showSaveDialog = false
            },
        )
    }
}

@Composable
private fun InteractiveEqCurveCanvas(
    bandGains: List<Float>,
    spectrum: AudioSpectrumSnapshot,
    activeBand: Int?,
    onActiveBandChanged: (Int?) -> Unit,
    onBandGainDragged: (Int, Float) -> Unit,
    onGestureFinished: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val bandCount = EqBandCodec.BAND_FREQUENCIES_HZ.size

    fun mapTouchToBandAndGain(pos: Offset, width: Float, height: Float): Pair<Int, Float> {
        val hPad = 14f
        val vPad = 16f
        val usableW = (width - hPad * 2f).coerceAtLeast(1f)
        val usableH = (height - vPad * 2f).coerceAtLeast(1f)
        val band = (((pos.x - hPad) / usableW) * (bandCount - 1)).roundToInt().coerceIn(0, bandCount - 1)
        val fracY = ((pos.y - vPad) / usableH).coerceIn(0f, 1f)
        val rawGain = 15f - fracY * 30f
        val snappedGain = ((rawGain * 2f).roundToInt() / 2f).coerceIn(-15f, 15f)
        return band to snappedGain
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(172.dp)
            .clip(RoundedCornerShape(12.dp))
            .pointerInput(bandCount) {
                detectTapGestures { offset ->
                    val (band, gain) = mapTouchToBandAndGain(
                        offset,
                        size.width.toFloat(),
                        size.height.toFloat(),
                    )
                    onBandGainDragged(band, gain)
                    onGestureFinished()
                }
            }
            .pointerInput(bandCount) {
                detectDragGestures(
                    onDragStart = { start ->
                        val (band, gain) = mapTouchToBandAndGain(
                            start,
                            size.width.toFloat(),
                            size.height.toFloat(),
                        )
                        onActiveBandChanged(band)
                        onBandGainDragged(band, gain)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val (band, gain) = mapTouchToBandAndGain(
                            change.position,
                            size.width.toFloat(),
                            size.height.toFloat(),
                        )
                        onActiveBandChanged(band)
                        onBandGainDragged(band, gain)
                    },
                    onDragEnd = onGestureFinished,
                    onDragCancel = onGestureFinished,
                )
            },
    ) {
        val hPad = 12.dp.toPx()
        val vPad = 14.dp.toPx()
        val usableW = size.width - hPad * 2f
        val usableH = size.height - vPad * 2f
        val zeroY = vPad + usableH * 0.5f

        // Background horizontal dB grid lines (+15, +7.5, 0, -7.5, -15)
        for (step in 0..4) {
            val y = vPad + usableH * (step / 4f)
            val isZero = step == 2
            drawLine(
                color = if (isZero) Color.White.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = if (isZero) 1.5.dp.toPx() else 1.dp.toPx(),
            )
        }

        // Real-time live PCM spectrum bars behind EQ curve
        if (spectrum.isSignalPresent) {
            val specCount = spectrum.bands.size
            val specStep = size.width / specCount.toFloat()
            val barW = (specStep * 0.48f).coerceAtLeast(3.dp.toPx())
            spectrum.bands.forEachIndexed { i, energy ->
                val barH = (size.height * 0.72f * energy).coerceAtLeast(4.dp.toPx())
                val left = i * specStep + (specStep - barW) / 2f
                drawRoundRect(
                    color = primary.copy(alpha = 0.18f),
                    topLeft = Offset(left, size.height - barH),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
        }

        // Compute EQ node points
        val points = List(bandCount) { i ->
            val gain = bandGains.getOrElse(i) { 0f }.coerceIn(-15f, 15f)
            val x = hPad + (i.toFloat() / (bandCount - 1).coerceAtLeast(1)) * usableW
            val y = vPad + ((15f - gain) / 30f) * usableH
            Offset(x, y)
        }

        // Smooth cubic curve path
        val curvePath = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (i in 0 until points.lastIndex) {
                val p0 = points[i]
                val p1 = points[i + 1]
                val midX = (p0.x + p1.x) * 0.5f
                cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
            }
        }
        val fillPath = Path().apply {
            addPath(curvePath)
            lineTo(points.last().x, zeroY)
            lineTo(points.first().x, zeroY)
            close()
        }

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    primary.copy(alpha = 0.30f),
                    tertiary.copy(alpha = 0.08f),
                ),
            ),
        )
        drawPath(
            path = curvePath,
            brush = Brush.horizontalGradient(listOf(primary, tertiary)),
            style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round),
        )

        // Draw tactile band handles
        points.forEachIndexed { idx, pt ->
            val isActive = idx == activeBand
            val radius = if (isActive) 7.dp.toPx() else 4.dp.toPx()
            if (isActive) {
                drawCircle(
                    color = primary.copy(alpha = 0.28f),
                    radius = 13.dp.toPx(),
                    center = pt,
                )
            }
            drawCircle(
                color = if (isActive) Color.White else primary,
                radius = radius,
                center = pt,
            )
        }
    }
}

@Composable
private fun DspCardSurface(
    content: @Composable () -> Unit,
) {
    Surface(
        color = Color(0xFF0A0F1B),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(18.dp)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun DspStatusPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    highlighted: Boolean,
) {
    val accent = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.13f))
            .border(1.dp, accent.copy(alpha = 0.30f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun DspLabeledSlider(
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
        )
    }
}

@Composable
private fun DspToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SavePresetDialog(
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0B111E),
        title = { Text("Save Custom EQ Preset", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 32) name = it },
                label = { Text("Preset name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = { onSave(name) },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun formatFreqHz(hz: Int): String =
    if (hz >= 1_000) {
        val k = hz / 1_000f
        if (k % 1f == 0f) "${k.toInt()} kHz" else String.format(Locale.US, "%.1f kHz", k)
    } else {
        "$hz Hz"
    }
