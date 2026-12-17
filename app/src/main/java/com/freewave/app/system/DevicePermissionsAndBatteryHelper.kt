package com.freewave.app.system

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

data class DeviceReadinessStatus(
    val notificationsGranted: Boolean,
    val mediaAudioGranted: Boolean,
    val installUnknownAppsGranted: Boolean,
    val batteryUnrestricted: Boolean,
    val manufacturerDisplay: String,
    val oemBatteryGuidance: String,
) {
    val allEssentialGranted: Boolean
        get() = notificationsGranted && mediaAudioGranted && installUnknownAppsGranted && batteryUnrestricted
}

object DevicePermissionsAndBatteryHelper {

    fun isNotificationsPermissionRequired(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= Build.VERSION_CODES.TIRAMISU

    fun audioReadPermissionForSdk(sdkInt: Int = Build.VERSION.SDK_INT): String =
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun shouldShowPermissionsOnboarding(
        dismissed: Boolean,
        status: DeviceReadinessStatus,
    ): Boolean = !dismissed && !status.allEssentialGranted

    fun readinessStatus(context: Context): DeviceReadinessStatus {
        val notificationsGranted = if (isNotificationsPermissionRequired()) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val audioPermission = audioReadPermissionForSdk()
        val mediaAudioGranted = ContextCompat.checkSelfPermission(
            context,
            audioPermission,
        ) == PackageManager.PERMISSION_GRANTED

        val installGranted = runCatching {
            context.packageManager.canRequestPackageInstalls()
        }.getOrDefault(false)

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryUnrestricted = runCatching {
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        }.getOrDefault(false)

        val manufacturer = Build.MANUFACTURER.orEmpty().trim().ifBlank { "Android" }
        return DeviceReadinessStatus(
            notificationsGranted = notificationsGranted,
            mediaAudioGranted = mediaAudioGranted,
            installUnknownAppsGranted = installGranted,
            batteryUnrestricted = batteryUnrestricted,
            manufacturerDisplay = manufacturer,
            oemBatteryGuidance = oemBatteryGuidanceForManufacturer(manufacturer),
        )
    }

    fun oemBatteryGuidanceForManufacturer(manufacturer: String): String {
        val m = manufacturer.lowercase()
        return when {
            m.contains("xiaomi") || m.contains("poco") || m.contains("redmi") ->
                "HyperOS / MIUI: Set Battery saver to \"No restrictions\" and enable Autostart for uninterrupted lock-screen audio."
            m.contains("samsung") ->
                "Samsung One UI: Open Battery -> select \"Unrestricted\" so Android never puts FreeWave playback to deep sleep."
            m.contains("oneplus") || m.contains("oppo") || m.contains("realme") ->
                "OxygenOS / ColorOS: Enable \"Allow background activity\" so downloads and EQ stay active in pocket."
            m.contains("vivo") || m.contains("iqoo") ->
                "Funtouch OS: Allow High background power consumption so playback services never get suspended."
            m.contains("huawei") || m.contains("honor") ->
                "EMUI / MagicOS: Switch App Launch to Manual and keep Run in background enabled."
            else ->
                "Set Battery usage to Unrestricted so background streaming, Bluetooth controls, and offline downloads never pause."
        }
    }

    fun createUnknownAppSourcesIntent(context: Context): Intent {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val manageIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (manageIntent.resolveActivity(context.packageManager) != null) {
            manageIntent
        } else {
            createAppDetailsIntent(context)
        }
    }

    @SuppressLint("BatteryLife")
    fun createBatteryUnrestrictedIntent(context: Context): Intent {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val alreadyIgnored = runCatching {
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)

        if (!alreadyIgnored) {
            val directPrompt = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (directPrompt.resolveActivity(context.packageManager) != null) {
                return directPrompt
            }
        }
        val settingsList = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (settingsList.resolveActivity(context.packageManager) != null) {
            return settingsList
        }
        return createAppDetailsIntent(context)
    }

    fun createAppDetailsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
