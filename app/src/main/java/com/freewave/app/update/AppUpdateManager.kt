package com.freewave.app.update

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.freewave.app.BuildConfig
import com.freewave.app.MainActivity
import com.freewave.app.R
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.playback.cache.DownloadFormatting
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppUpdateManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val downloader: ResumableApkDownloader,
    private val preferencesRepository: PreferencesRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _uiState = MutableStateFlow(
        AppUpdateUiState(
            currentVersionName = BuildConfig.VERSION_NAME,
        ),
    )
    val uiState: StateFlow<AppUpdateUiState> = _uiState.asStateFlow()

    private var downloadJob: Job? = null

    init {
        observePreferences()
        observeInstallResults()
    }

    private fun observePreferences() {
        scope.launch {
            preferencesRepository.preferences.collect { prefs ->
                _uiState.update {
                    it.copy(
                        lastCheckedAtMs = prefs.lastUpdateCheckAtMs,
                        autoCheckEnabled = prefs.autoUpdateCheckEnabled,
                    )
                }
            }
        }
    }

    private fun observeInstallResults() {
        scope.launch {
            InstallStatusBridge.status.collect { installStatus ->
                if (installStatus == null) return@collect
                when (installStatus.statusCode) {
                    PackageInstaller.STATUS_SUCCESS -> {
                        _uiState.update {
                            it.copy(
                                phase = UpdatePhase.UP_TO_DATE,
                                statusMessage = installStatus.message,
                                errorMessage = null,
                            )
                        }
                    }
                    else -> {
                        _uiState.update { current ->
                            val fallbackPhase = if (!current.downloadedApkPath.isNullOrBlank()) {
                                UpdatePhase.READY_TO_INSTALL
                            } else {
                                UpdatePhase.ERROR
                            }
                            current.copy(
                                phase = fallbackPhase,
                                errorMessage = installStatus.message,
                            )
                        }
                    }
                }
            }
        }
    }

    fun scheduleDailyBackgroundChecks() {
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val workRequest = PeriodicWorkRequestBuilder<UpdateCheckWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_UPDATE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                workRequest,
            )
        }
    }

    fun triggerThrottledLaunchCheck() {
        scope.launch {
            checkForUpdates(force = false)
        }
    }

    suspend fun checkForUpdates(force: Boolean = false): AppReleaseInfo? = withContext(Dispatchers.IO) {
        val prefs = runCatching { preferencesRepository.preferences.first() }.getOrNull()
        val nowMs = System.currentTimeMillis()
        if (!force) {
            if (prefs?.autoUpdateCheckEnabled == false) return@withContext null
            val lastCheck = prefs?.lastUpdateCheckAtMs ?: 0L
            if (lastCheck > 0L && (nowMs - lastCheck) < LAUNCH_CHECK_THROTTLE_MS) {
                return@withContext _uiState.value.availableRelease
            }
        }

        val phaseNow = _uiState.value.phase
        if (phaseNow == UpdatePhase.DOWNLOADING ||
            phaseNow == UpdatePhase.VERIFYING ||
            phaseNow == UpdatePhase.INSTALLING
        ) {
            return@withContext _uiState.value.availableRelease
        }

        _uiState.update {
            it.copy(
                phase = UpdatePhase.CHECKING,
                errorMessage = null,
                statusMessage = if (force) "Checking GitHub Releases..." else it.statusMessage,
            )
        }

        return@withContext try {
            val url = "https://api.github.com/repos/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/releases/latest"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "FreeWave/${BuildConfig.VERSION_NAME}")
                .build()

            val bodyJson = okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 404) {
                        // Repo has no published release tag yet -> treat gracefully as up-to-date.
                        runCatching { preferencesRepository.setLastUpdateCheckAtMs(nowMs) }
                        _uiState.update {
                            it.copy(
                                phase = UpdatePhase.UP_TO_DATE,
                                availableRelease = null,
                                lastCheckedAtMs = nowMs,
                                statusMessage = if (force) "You are on the latest version (${BuildConfig.VERSION_NAME})" else null,
                                errorMessage = null,
                            )
                        }
                        return@withContext null
                    }
                    throw java.io.IOException("GitHub Releases API returned HTTP ${resp.code}")
                }
                resp.body.string()
            }

            var parsed = GitHubReleaseParser.parseLatestRelease(bodyJson, BuildConfig.VERSION_NAME)
            if (parsed != null && parsed.expectedSha256Hex.isNullOrBlank() && !parsed.sha256AssetUrl.isNullOrBlank()) {
                val fetchedSha = runCatching {
                    val shaReq = Request.Builder().url(parsed.sha256AssetUrl).get().build()
                    okHttpClient.newCall(shaReq).execute().use { shaResp ->
                        if (shaResp.isSuccessful) {
                            GitHubReleaseParser.parseSha256ChecksumText(shaResp.body.string())
                        } else {
                            null
                        }
                    }
                }.getOrNull()
                if (!fetchedSha.isNullOrBlank()) {
                    parsed = parsed.copy(expectedSha256Hex = fetchedSha)
                }
            }

            runCatching { preferencesRepository.setLastUpdateCheckAtMs(nowMs) }

            if (parsed != null) {
                val localPartOrFinal = File(
                    File(context.filesDir, "updates"),
                    "FreeWave-${parsed.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk",
                )
                val alreadyReady = localPartOrFinal.exists() && (
                    parsed.expectedSha256Hex.isNullOrBlank() ||
                        GitHubReleaseParser.verifyFileSha256(localPartOrFinal, parsed.expectedSha256Hex)
                    )
                _uiState.update {
                    it.copy(
                        phase = if (alreadyReady) UpdatePhase.READY_TO_INSTALL else UpdatePhase.UPDATE_AVAILABLE,
                        availableRelease = parsed,
                        downloadedApkPath = if (alreadyReady) localPartOrFinal.absolutePath else null,
                        totalBytes = parsed.apkSizeBytes,
                        progressFraction = if (alreadyReady) 1f else 0f,
                        lastCheckedAtMs = nowMs,
                        errorMessage = null,
                        statusMessage = "Version ${parsed.versionName} available",
                    )
                }
                postUpdateAvailableNotification(parsed)
                parsed
            } else {
                _uiState.update {
                    it.copy(
                        phase = UpdatePhase.UP_TO_DATE,
                        availableRelease = null,
                        downloadedApkPath = null,
                        lastCheckedAtMs = nowMs,
                        errorMessage = null,
                        statusMessage = if (force) "Up to date (${BuildConfig.VERSION_NAME})" else null,
                    )
                }
                null
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Log.w(TAG, "Update check failed: ${err.message}")
            _uiState.update {
                it.copy(
                    phase = if (it.availableRelease != null) UpdatePhase.UPDATE_AVAILABLE else UpdatePhase.ERROR,
                    errorMessage = if (force) (err.message ?: "Unable to reach GitHub Releases") else null,
                    statusMessage = if (force) "Check failed" else it.statusMessage,
                )
            }
            null
        }
    }

    fun startOrResumeDownload() {
        val release = _uiState.value.availableRelease ?: return
        if (downloadJob?.isActive == true) return
        InstallStatusBridge.clear()

        downloadJob = scope.launch {
            _uiState.update {
                it.copy(
                    phase = UpdatePhase.DOWNLOADING,
                    totalBytes = release.apkSizeBytes,
                    errorMessage = null,
                    statusMessage = "Starting download...",
                )
            }

            val result = downloader.downloadWithResume(context = context, release = release) { event ->
                when (event) {
                    is ResumableApkDownloader.DownloadEvent.Progress -> {
                        val frac = if (event.totalBytes > 0L) {
                            (event.downloadedBytes.toFloat() / event.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val summary = DownloadFormatting.formatProgressSummary(
                            bytesDownloaded = event.downloadedBytes,
                            contentLength = event.totalBytes,
                            speedBytesPerSec = event.speedBytesPerSec,
                        )
                        _uiState.update {
                            it.copy(
                                phase = UpdatePhase.DOWNLOADING,
                                downloadedBytes = event.downloadedBytes,
                                totalBytes = event.totalBytes,
                                progressFraction = frac,
                                speedBytesPerSec = event.speedBytesPerSec,
                                statusMessage = summary,
                            )
                        }
                        postDownloadProgressNotification(
                            release = release,
                            progressPercent = (frac * 100).toInt(),
                            indeterminate = event.totalBytes <= 0L,
                            text = summary,
                        )
                    }
                    is ResumableApkDownloader.DownloadEvent.WaitingForNetwork -> {
                        val msg = DownloadFormatting.formatProgressSummary(
                            bytesDownloaded = event.downloadedBytes,
                            contentLength = event.totalBytes,
                            speedBytesPerSec = 0L,
                            isWaitingForNetwork = true,
                        )
                        _uiState.update {
                            it.copy(
                                phase = UpdatePhase.PAUSED_WAITING_NETWORK,
                                downloadedBytes = event.downloadedBytes,
                                totalBytes = event.totalBytes,
                                speedBytesPerSec = 0L,
                                statusMessage = msg,
                            )
                        }
                        postDownloadProgressNotification(
                            release = release,
                            progressPercent = if (event.totalBytes > 0L) {
                                ((event.downloadedBytes * 100L) / event.totalBytes).toInt()
                            } else {
                                0
                            },
                            indeterminate = true,
                            text = msg,
                        )
                    }
                    ResumableApkDownloader.DownloadEvent.Verifying -> {
                        _uiState.update {
                            it.copy(
                                phase = UpdatePhase.VERIFYING,
                                speedBytesPerSec = 0L,
                                statusMessage = "Verifying SHA-256 signature & integrity...",
                            )
                        }
                    }
                }
            }

            result.fold(
                onSuccess = { apkFile ->
                    _uiState.update {
                        it.copy(
                            phase = UpdatePhase.READY_TO_INSTALL,
                            downloadedApkPath = apkFile.absolutePath,
                            downloadedBytes = apkFile.length(),
                            totalBytes = apkFile.length(),
                            progressFraction = 1f,
                            speedBytesPerSec = 0L,
                            errorMessage = null,
                            statusMessage = "Verified & ready to install",
                        )
                    }
                    postReadyToInstallNotification(release)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            phase = UpdatePhase.ERROR,
                            speedBytesPerSec = 0L,
                            errorMessage = err.message ?: "Download failed",
                            statusMessage = "Paused — tap Retry to resume",
                        )
                    }
                },
            )
        }
    }

    fun pauseOrCancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _uiState.update { current ->
            current.copy(
                phase = UpdatePhase.UPDATE_AVAILABLE,
                speedBytesPerSec = 0L,
                statusMessage = "Download paused — partial progress kept",
            )
        }
        runCatching { NotificationManagerCompat.from(context).cancel(UPDATE_NOTIFICATION_ID) }
    }

    suspend fun launchInstall(): ApkInstallLaunchResult {
        val path = _uiState.value.downloadedApkPath
            ?: return ApkInstallLaunchResult.Failed("Update APK is not downloaded yet")
        _uiState.update { it.copy(phase = UpdatePhase.INSTALLING, errorMessage = null) }
        val result = ApkInstallerHelper.installApk(context, File(path))
        if (result !is ApkInstallLaunchResult.Dispatched) {
            _uiState.update {
                it.copy(
                    phase = UpdatePhase.READY_TO_INSTALL,
                    errorMessage = (result as? ApkInstallLaunchResult.Failed)?.reason,
                )
            }
        }
        return result
    }

    fun setAutoCheckEnabled(enabled: Boolean) {
        scope.launch {
            preferencesRepository.setAutoUpdateCheckEnabled(enabled)
        }
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun ensureUpdateChannel() {
        runCatching {
            androidx.media3.common.util.NotificationUtil.createNotificationChannel(
                context,
                UPDATE_CHANNEL_ID,
                R.string.update_channel_name,
                R.string.update_channel_description,
                androidx.media3.common.util.NotificationUtil.IMPORTANCE_DEFAULT,
            )
        }
    }

    private fun buildOpenUpdaterPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            context,
            4010,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_UPDATE_DIALOG, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun postUpdateAvailableNotification(release: AppReleaseInfo) {
        if (!canPostNotifications()) return
        ensureUpdateChannel()
        val notification = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_freewave_notification)
            .setContentTitle("FreeWave ${release.versionName} Available")
            .setContentText("Tap to download and update without losing your playlists or settings.")
            .setContentIntent(buildOpenUpdaterPendingIntent())
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(UPDATE_NOTIFICATION_ID, notification) }
    }

    private fun postDownloadProgressNotification(
        release: AppReleaseInfo,
        progressPercent: Int,
        indeterminate: Boolean,
        text: String,
    ) {
        if (!canPostNotifications()) return
        ensureUpdateChannel()
        val notification = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_freewave_notification)
            .setContentTitle("Downloading FreeWave ${release.versionName}")
            .setContentText(text)
            .setContentIntent(buildOpenUpdaterPendingIntent())
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(UPDATE_NOTIFICATION_ID, notification) }
    }

    private fun postReadyToInstallNotification(release: AppReleaseInfo) {
        if (!canPostNotifications()) return
        ensureUpdateChannel()
        val notification = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_freewave_notification)
            .setContentTitle("FreeWave ${release.versionName} Ready to Install")
            .setContentText("SHA-256 verified. Tap to install in-place cleanly.")
            .setContentIntent(buildOpenUpdaterPendingIntent())
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(UPDATE_NOTIFICATION_ID, notification) }
    }

    companion object {
        private const val TAG = "AppUpdateManager"
        private const val UNIQUE_UPDATE_WORK_NAME = "freewave_daily_update_check"
        private const val UPDATE_CHANNEL_ID = "freewave_updates"
        private const val UPDATE_NOTIFICATION_ID = 3001
        private const val LAUNCH_CHECK_THROTTLE_MS = 12L * 60 * 60 * 1000L
        const val EXTRA_OPEN_UPDATE_DIALOG = "com.freewave.extra.OPEN_UPDATE_DIALOG"
    }
}

class UpdateCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface UpdateWorkerEntryPoint {
        fun appUpdateManager(): AppUpdateManager
    }

    override suspend fun doWork(): Result {
        return runCatching {
            val ep = EntryPointAccessors.fromApplication(applicationContext, UpdateWorkerEntryPoint::class.java)
            ep.appUpdateManager().checkForUpdates(force = false)
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }
}
