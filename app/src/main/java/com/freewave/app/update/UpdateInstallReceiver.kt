package com.freewave.app.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class InstallSessionStatus(
    val statusCode: Int,
    val message: String?,
    val timestampMs: Long = System.currentTimeMillis(),
)

object InstallStatusBridge {
    private val _status = MutableStateFlow<InstallSessionStatus?>(null)
    val status: StateFlow<InstallSessionStatus?> = _status.asStateFlow()

    internal fun report(statusCode: Int, message: String?) {
        _status.value = InstallSessionStatus(statusCode = statusCode, message = message)
    }

    fun clear() {
        _status.value = null
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java,
                )
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmIntent) }
                        .onFailure { err ->
                            Log.w(TAG, "Unable to launch package installer confirmation: ${err.message}")
                            InstallStatusBridge.report(PackageInstaller.STATUS_FAILURE, err.message)
                        }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                InstallStatusBridge.report(PackageInstaller.STATUS_SUCCESS, "FreeWave updated cleanly")
            }
            else -> {
                Log.w(TAG, "Update install status=$status msg=$message")
                InstallStatusBridge.report(status, message ?: "Installation cancelled or blocked (code $status)")
            }
        }
    }

    companion object {
        private const val TAG = "UpdateInstallReceiver"
    }
}
