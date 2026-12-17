package com.freewave.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.freewave.app.playback.cache.DownloadFormatting
import com.freewave.app.ui.downloads.CircularSweepRing
import com.freewave.app.ui.theme.liquidGlass
import com.freewave.app.update.AppUpdateUiState
import com.freewave.app.update.UpdatePhase
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

@Composable
fun AppUpdateDialog(
    state: AppUpdateUiState,
    hazeState: HazeState?,
    onDownloadOrResume: () -> Unit,
    onPauseDownload: () -> Unit,
    onInstallNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val release = state.availableRelease ?: return

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(hazeState = hazeState, cornerRadius = 24.dp, useRefraction = false),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "FreeWave ${release.versionName}",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        val sizeText = if (release.apkSizeBytes > 0L) {
                            " • ${DownloadFormatting.formatSizeMb(release.apkSizeBytes)}"
                        } else {
                            ""
                        }
                        Text(
                            text = "Current ${state.currentVersionName}$sizeText",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 170.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = release.changelogMarkdown,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    )
                }

                Text(
                    text = "Updates keep all playlists, Liked Songs, accounts, EQ presets, and offline tracks intact.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                )

                when (state.phase) {
                    UpdatePhase.DOWNLOADING,
                    UpdatePhase.PAUSED_WAITING_NETWORK,
                    UpdatePhase.VERIFYING -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(36.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularSweepRing(
                                    progress = state.progressFraction,
                                    indeterminate = state.phase != UpdatePhase.DOWNLOADING || state.totalBytes <= 0L,
                                    ringColor = if (state.phase == UpdatePhase.PAUSED_WAITING_NETWORK) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
                                    strokeWidth = 3.dp,
                                    size = 36.dp,
                                )
                                if (state.phase == UpdatePhase.DOWNLOADING && state.progressFraction > 0f) {
                                    Text(
                                        text = "${(state.progressFraction * 100).roundToInt()}",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = state.statusMessage ?: "Downloading update...",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                LinearProgressIndicator(
                                    progress = { state.progressFraction.coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                )
                            }
                        }
                    }
                    UpdatePhase.READY_TO_INSTALL, UpdatePhase.INSTALLING -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (state.phase == UpdatePhase.INSTALLING) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Text(
                                text = if (!release.expectedSha256Hex.isNullOrBlank()) {
                                    "SHA-256 verified • Ready for seamless install"
                                } else {
                                    "APK downloaded • Ready to install"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    UpdatePhase.ERROR -> {
                        Text(
                            text = state.errorMessage ?: "Update failed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    else -> Unit
                }

                if (state.errorMessage != null && state.phase == UpdatePhase.READY_TO_INSTALL) {
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Later")
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    when (state.phase) {
                        UpdatePhase.DOWNLOADING, UpdatePhase.PAUSED_WAITING_NETWORK -> {
                            OutlinedButton(onClick = onPauseDownload) {
                                Text("Pause")
                            }
                        }
                        UpdatePhase.VERIFYING, UpdatePhase.INSTALLING -> Unit
                        UpdatePhase.READY_TO_INSTALL -> {
                            Button(onClick = onInstallNow) {
                                Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Install Now")
                            }
                        }
                        else -> {
                            Button(onClick = onDownloadOrResume) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (state.downloadedBytes > 0L) "Resume" else "Download & Update")
                            }
                        }
                    }
                }
            }
        }
    }
}
