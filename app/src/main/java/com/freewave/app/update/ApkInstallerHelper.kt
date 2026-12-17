package com.freewave.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.freewave.app.system.DevicePermissionsAndBatteryHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

sealed interface ApkInstallLaunchResult {
    data object Dispatched : ApkInstallLaunchResult
    data class RequiresInstallPermission(val settingsIntent: Intent) : ApkInstallLaunchResult
    data class Failed(val reason: String) : ApkInstallLaunchResult
}

object ApkInstallerHelper {
    private const val TAG = "ApkInstallerHelper"
    private const val INSTALL_REQUEST_CODE = 4001

    suspend fun installApk(
        context: Context,
        apkFile: File,
    ): ApkInstallLaunchResult = withContext(Dispatchers.IO) {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return@withContext ApkInstallLaunchResult.Failed("Downloaded APK file is missing")
        }

        val canInstall = runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        if (!canInstall) {
            return@withContext ApkInstallLaunchResult.RequiresInstallPermission(
                DevicePermissionsAndBatteryHelper.createUnknownAppSourcesIntent(context),
            )
        }

        // Prefer PackageInstaller session streaming for seamless in-place upgrades preserving
        // all Room DBs, DataStore settings, Keystore tokens, and offline downloads.
        val sessionAttempt = runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setSize(apkFile.length())
                setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("freewave_update.apk", 0L, apkFile.length()).use { out ->
                    apkFile.inputStream().use { input ->
                        input.copyTo(out, 32 * 1024)
                    }
                    session.fsync(out)
                }
                val callbackFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val statusIntent = PendingIntent.getBroadcast(
                    context,
                    INSTALL_REQUEST_CODE,
                    Intent(context, UpdateInstallReceiver::class.java),
                    callbackFlags,
                )
                session.commit(statusIntent.intentSender)
            }
            ApkInstallLaunchResult.Dispatched
        }

        if (sessionAttempt.isSuccess) {
            return@withContext sessionAttempt.getOrThrow()
        }
        Log.w(TAG, "PackageInstaller session fallback to FileProvider VIEW: ${sessionAttempt.exceptionOrNull()?.message}")

        runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            ApkInstallLaunchResult.Dispatched
        }.getOrElse { err ->
            ApkInstallLaunchResult.Failed(err.message ?: "Unable to launch package installer")
        }
    }
}
