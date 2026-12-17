package com.freewave.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freewave.app.system.DeviceReadinessStatus
import com.freewave.app.ui.theme.liquidGlass
import dev.chrisbanes.haze.HazeState

@Composable
fun SetupPermissionsSheetContent(
    status: DeviceReadinessStatus,
    onRequestNotifications: () -> Unit,
    onRequestMediaAudio: () -> Unit,
    onOpenInstallUnknownApps: () -> Unit,
    onRequestBatteryUnrestricted: () -> Unit,
    onGrantAllRemaining: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Setup Permissions & Background Guard",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Keep lock-screen music, live download progress, local FLAC files, and seamless app updates working reliably.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                )
            }
        }

        PermissionsChecklistRows(
            status = status,
            hazeState = null,
            onRequestNotifications = onRequestNotifications,
            onRequestMediaAudio = onRequestMediaAudio,
            onOpenInstallUnknownApps = onOpenInstallUnknownApps,
            onRequestBatteryUnrestricted = onRequestBatteryUnrestricted,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss) {
                Text(if (status.allEssentialGranted) "Close" else "Later")
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = {
                    if (status.allEssentialGranted) onDismiss() else onGrantAllRemaining()
                },
            ) {
                Text(if (status.allEssentialGranted) "All Set!" else "Grant & Setup")
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
    }
}

@Composable
fun PermissionsAndBatterySettingsCard(
    status: DeviceReadinessStatus,
    hazeState: HazeState?,
    onRequestNotifications: () -> Unit,
    onRequestMediaAudio: () -> Unit,
    onOpenInstallUnknownApps: () -> Unit,
    onRequestBatteryUnrestricted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(hazeState = hazeState, cornerRadius = 20.dp, useRefraction = false)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "Permissions & OEM Battery Guard",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            text = status.oemBatteryGuidance,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
        )
        PermissionsChecklistRows(
            status = status,
            hazeState = hazeState,
            onRequestNotifications = onRequestNotifications,
            onRequestMediaAudio = onRequestMediaAudio,
            onOpenInstallUnknownApps = onOpenInstallUnknownApps,
            onRequestBatteryUnrestricted = onRequestBatteryUnrestricted,
        )
    }
}

@Composable
private fun PermissionsChecklistRows(
    status: DeviceReadinessStatus,
    hazeState: HazeState?,
    onRequestNotifications: () -> Unit,
    onRequestMediaAudio: () -> Unit,
    onOpenInstallUnknownApps: () -> Unit,
    onRequestBatteryUnrestricted: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PermissionRow(
            icon = Icons.Rounded.NotificationsActive,
            title = "Player & Download Notifications",
            subtitle = "Media controls, lock-screen artwork, and live download bar",
            granted = status.notificationsGranted,
            actionLabel = "Allow",
            hazeState = hazeState,
            onAction = onRequestNotifications,
        )
        PermissionRow(
            icon = Icons.Rounded.FolderOpen,
            title = "Local Audio Library Access",
            subtitle = "Play and index FLAC, MP3, OGG, and M4A tracks on phone",
            granted = status.mediaAudioGranted,
            actionLabel = "Allow",
            hazeState = hazeState,
            onAction = onRequestMediaAudio,
        )
        PermissionRow(
            icon = Icons.Rounded.SystemUpdate,
            title = "Seamless In-App Updates",
            subtitle = "Install verified GitHub APK updates without leaving FreeWave",
            granted = status.installUnknownAppsGranted,
            actionLabel = "Enable",
            hazeState = hazeState,
            onAction = onOpenInstallUnknownApps,
        )
        PermissionRow(
            icon = Icons.Rounded.BatteryChargingFull,
            title = "Unrestricted Background Battery (${status.manufacturerDisplay})",
            subtitle = "Prevent HyperOS / OneUI / ColorOS from pausing music or Bluetooth",
            granted = status.batteryUnrestricted,
            actionLabel = "Unrestrict",
            hazeState = hazeState,
            onAction = onRequestBatteryUnrestricted,
        )
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    hazeState: HazeState?,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(hazeState = hazeState, cornerRadius = 14.dp, useRefraction = false)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (granted) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Granted",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        } else {
            FilledTonalButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}
