package com.freewave.app.playback.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.NotificationUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import com.freewave.app.MainActivity
import com.freewave.app.R
import com.freewave.app.playback.PlaybackTrack
import com.freewave.app.playback.cache.DownloadNotificationItemSnapshot
import com.freewave.app.playback.cache.DownloadSpeedTracker
import com.freewave.app.playback.cache.TrackDownloadState
import com.freewave.app.playback.cache.summarizeDownloadsForNotification
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(UnstableApi::class)
class FreeWaveDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    FAST_NOTIFICATION_UPDATE_INTERVAL_MS,
    DOWNLOAD_CHANNEL_ID,
    R.string.download_channel_name,
    R.string.download_channel_description,
) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DownloadEntryPoint {
        fun downloadManager(): DownloadManager
    }

    private val channelInitialized = AtomicBoolean(false)
    private val notificationSpeedTracker = DownloadSpeedTracker()

    override fun getDownloadManager(): DownloadManager {
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            DownloadEntryPoint::class.java,
        )
        return entryPoint.downloadManager()
    }

    override fun getScheduler(): Scheduler? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_ALL_DOWNLOADS -> {
                val manager = getDownloadManager()
                manager.currentDownloads
                    .filter {
                        it.state == Download.STATE_DOWNLOADING ||
                            it.state == Download.STATE_QUEUED ||
                            it.state == Download.STATE_RESTARTING ||
                            it.state == Download.STATE_STOPPED
                    }
                    .forEach { manager.removeDownload(it.request.id) }
                notificationSpeedTracker.clearAll()
            }
            ACTION_RETRY_FAILED_DOWNLOADS -> {
                val manager = getDownloadManager()
                val failedRequests = mutableListOf<DownloadRequest>()
                runCatching { manager.downloadIndex.getDownloads(Download.STATE_FAILED) }.getOrNull()?.use { cursor ->
                    while (cursor.moveToNext()) {
                        failedRequests += cursor.download.request
                    }
                }
                failedRequests.forEach { manager.addDownload(it) }
                manager.resumeDownloads()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int,
    ): Notification {
        ensureNotificationChannel()
        val snapshots = downloads.map { dl ->
            val (decodedTitle, decodedArtist) = decodeRequestMetadata(
                data = dl.request.data,
                fallbackId = dl.request.id,
            )
            DownloadNotificationItemSnapshot(
                contentId = dl.request.id,
                title = decodedTitle,
                artist = decodedArtist,
                state = when (dl.state) {
                    Download.STATE_COMPLETED -> TrackDownloadState.COMPLETED
                    Download.STATE_DOWNLOADING, Download.STATE_RESTARTING -> TrackDownloadState.DOWNLOADING
                    Download.STATE_QUEUED, Download.STATE_STOPPED -> TrackDownloadState.QUEUED
                    Download.STATE_FAILED -> TrackDownloadState.FAILED
                    else -> TrackDownloadState.NOT_DOWNLOADED
                },
                percent = dl.percentDownloaded,
                bytesDownloaded = dl.bytesDownloaded,
                contentLength = dl.contentLength,
            )
        }
        return buildRichDownloadNotification(
            context = this,
            channelId = DOWNLOAD_CHANNEL_ID,
            items = snapshots,
            notMetRequirements = notMetRequirements,
            speedTracker = notificationSpeedTracker,
        )
    }

    private fun ensureNotificationChannel() {
        if (channelInitialized.compareAndSet(false, true)) {
            NotificationUtil.createNotificationChannel(
                this,
                DOWNLOAD_CHANNEL_ID,
                R.string.download_channel_name,
                R.string.download_channel_description,
                NotificationUtil.IMPORTANCE_LOW,
            )
        }
    }

    companion object {
        const val DOWNLOAD_CHANNEL_ID = "freewave_downloads"
        const val ACTION_CANCEL_ALL_DOWNLOADS = "com.freewave.app.action.CANCEL_ALL_DOWNLOADS"
        const val ACTION_RETRY_FAILED_DOWNLOADS = "com.freewave.app.action.RETRY_FAILED_DOWNLOADS"
        const val EXTRA_OPEN_DOWNLOADS_TAB = "com.freewave.extra.OPEN_DOWNLOADS_TAB"

        private const val FOREGROUND_NOTIFICATION_ID = 2001
        private const val FAST_NOTIFICATION_UPDATE_INTERVAL_MS = 500L
        private const val METADATA_DELIMITER = "\n"

        fun enqueueDownload(context: Context, track: PlaybackTrack) {
            val request = DownloadRequest.Builder(track.cacheKey, Uri.parse(track.uri))
                .setCustomCacheKey(track.cacheKey)
                .setData(encodeRequestMetadata(track.title, track.artist))
                .build()
            sendAddDownload(
                context,
                FreeWaveDownloadService::class.java,
                request,
                /* foreground = */ false,
            )
        }

        fun removeDownload(context: Context, contentId: String) {
            sendRemoveDownload(
                context,
                FreeWaveDownloadService::class.java,
                contentId,
                /* foreground = */ false,
            )
        }

        internal fun encodeRequestMetadata(title: String, artist: String): ByteArray {
            val cleanTitle = title.replace('\n', ' ').trim()
            val cleanArtist = artist.replace('\n', ' ').trim()
            return "$cleanTitle$METADATA_DELIMITER$cleanArtist".toByteArray(Charsets.UTF_8)
        }

        internal fun decodeRequestMetadata(data: ByteArray, fallbackId: String): Pair<String, String> {
            val fallbackTitle = fallbackId.removePrefix("ytm:").removePrefix("spotify:")
            if (data.isEmpty()) return fallbackTitle to "FreeWave"
            val parts = data.toString(Charsets.UTF_8).split(METADATA_DELIMITER, limit = 2)
            val title = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: fallbackTitle
            val artist = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "FreeWave"
            return title to artist
        }

        @VisibleForTesting
        internal fun buildRichDownloadNotification(
            context: Context,
            channelId: String = DOWNLOAD_CHANNEL_ID,
            items: List<DownloadNotificationItemSnapshot>,
            notMetRequirements: Int = 0,
            speedTracker: DownloadSpeedTracker = DownloadSpeedTracker(),
            nowMs: Long = System.currentTimeMillis(),
        ): Notification {
            val summary = summarizeDownloadsForNotification(
                items = items,
                notMetRequirements = notMetRequirements,
                speedTracker = speedTracker,
                nowMs = nowMs,
            )

            val contentIntent = PendingIntent.getActivity(
                context,
                1001,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_OPEN_DOWNLOADS_TAB, true)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_freewave_notification)
                .setContentTitle(summary.title)
                .setContentText(summary.text)
                .setContentIntent(contentIntent)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setOngoing(summary.hasActive || summary.hasQueuedOrWaiting)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)

            if (summary.hasActive || summary.hasQueuedOrWaiting) {
                builder.setProgress(100, summary.progressPercent, summary.indeterminate)
            }

            if (summary.detailLines.size > 1) {
                builder.setStyle(
                    NotificationCompat.BigTextStyle()
                        .setBigContentTitle(summary.title)
                        .bigText(
                            buildString {
                                append(summary.text)
                                summary.detailLines.forEach { line ->
                                    append('\n').append(line)
                                }
                            },
                        ),
                )
            }

            if (summary.hasFailed || (summary.hasQueuedOrWaiting && !summary.hasActive)) {
                val retryPending = PendingIntent.getService(
                    context,
                    1002,
                    Intent(context, FreeWaveDownloadService::class.java).setAction(ACTION_RETRY_FAILED_DOWNLOADS),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(
                    0,
                    context.getString(R.string.download_action_retry),
                    retryPending,
                )
            }

            if (summary.hasActive || summary.hasQueuedOrWaiting || summary.hasFailed) {
                val cancelPending = PendingIntent.getService(
                    context,
                    1003,
                    Intent(context, FreeWaveDownloadService::class.java).setAction(ACTION_CANCEL_ALL_DOWNLOADS),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(
                    0,
                    context.getString(R.string.download_action_cancel),
                    cancelPending,
                )
            }

            return builder.build()
        }
    }
}
