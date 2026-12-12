package com.freewave.app.playback.service

import android.app.Notification
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.NotificationUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import com.freewave.app.R
import com.freewave.app.playback.PlaybackTrack
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@OptIn(UnstableApi::class)
class FreeWaveDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    DOWNLOAD_CHANNEL_ID,
    R.string.download_channel_name,
    R.string.download_channel_description,
) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DownloadEntryPoint {
        fun downloadManager(): DownloadManager
    }

    private val notificationHelper: DownloadNotificationHelper by lazy {
        NotificationUtil.createNotificationChannel(
            this,
            DOWNLOAD_CHANNEL_ID,
            R.string.download_channel_name,
            R.string.download_channel_description,
            NotificationUtil.IMPORTANCE_LOW,
        )
        DownloadNotificationHelper(this, DOWNLOAD_CHANNEL_ID)
    }

    override fun getDownloadManager(): DownloadManager {
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            DownloadEntryPoint::class.java,
        )
        return entryPoint.downloadManager()
    }

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int,
    ): Notification {
        return notificationHelper.buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            /* contentIntent = */ null,
            /* message = */ null,
            downloads,
            notMetRequirements,
        )
    }

    companion object {
        const val DOWNLOAD_CHANNEL_ID = "freewave_downloads"
        private const val FOREGROUND_NOTIFICATION_ID = 2001

        fun enqueueDownload(context: Context, track: PlaybackTrack) {
            val request = DownloadRequest.Builder(track.cacheKey, Uri.parse(track.uri))
                .setCustomCacheKey(track.cacheKey)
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
    }
}
