package com.freewave.app.playback.service

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import com.freewave.app.R
import com.freewave.app.playback.SleepTimerStateHolder
import java.util.Locale

/**
 * Customizes Media3's foreground notification with FreeWave's monochrome soundwave small icon,
 * rich metadata formatting, and active sleep-timer countdown status.
 */
@OptIn(UnstableApi::class)
class FreeWaveMediaNotificationProvider(
    context: Context,
    private val sleepTimerStateHolder: SleepTimerStateHolder,
) : DefaultMediaNotificationProvider(
    context.applicationContext,
    NotificationIdProvider { NOTIFICATION_ID },
    CHANNEL_ID,
    R.string.notification_channel_now_playing,
) {
    init {
        setSmallIcon(R.drawable.ic_freewave_notification)
    }

    override fun getNotificationContentTitle(metadata: MediaMetadata): CharSequence? {
        return metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "FreeWave"
    }

    override fun getNotificationContentText(metadata: MediaMetadata): CharSequence? {
        val artist = metadata.artist?.toString()?.takeIf { it.isNotBlank() }
        val album = metadata.albumTitle?.toString()?.takeIf { it.isNotBlank() }
        val sleepRemainingMs = sleepTimerStateHolder.status.value.remainingMs
        val sleepSuffix = sleepRemainingMs?.takeIf { it > 0L }?.let { "Sleep ${formatCompactTimer(it)}" }

        val parts = listOfNotNull(artist, album, sleepSuffix)
        return if (parts.isEmpty()) "Playing audio" else parts.joinToString(" • ")
    }

    private fun formatCompactTimer(ms: Long): String {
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

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "default_channel_id"
    }
}
