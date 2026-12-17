package com.freewave.app.playback.cache

import android.app.Application
import android.app.Notification
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.playback.service.FreeWaveDownloadService
import com.freewave.app.ui.downloads.aggregateDownloadTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DownloadTelemetryAndNotificationTest {

    @Test
    fun downloadSpeedTrackerSmoothsEmaDecaysOnStallAndResetsOnCompletion() {
        val tracker = DownloadSpeedTracker()

        assertEquals(0L, tracker.recordSample("id1", TrackDownloadState.DOWNLOADING, 0L, nowMs = 1_000L))
        assertEquals(
            2_000_000L,
            tracker.recordSample("id1", TrackDownloadState.DOWNLOADING, 2_000_000L, nowMs = 2_000L),
        )
        // Next second receives 1,000,000 bytes -> EMA = 0.65*2,000,000 + 0.35*1,000,000 = 1,650,000
        assertEquals(
            1_650_000L,
            tracker.recordSample("id1", TrackDownloadState.DOWNLOADING, 3_000_000L, nowMs = 3_000L),
        )
        // Stalled >= 2.5s -> decays cleanly instead of freezing stale peak speed
        val decayed = tracker.recordSample("id1", TrackDownloadState.DOWNLOADING, 3_000_000L, nowMs = 6_000L)
        assertEquals(742_500L, decayed)

        // Completion clears tracker state
        assertEquals(0L, tracker.recordSample("id1", TrackDownloadState.COMPLETED, 3_000_000L, nowMs = 7_000L))
    }

    @Test
    fun downloadFormattingFormatsMbSpeedKnownAndUnknownLengths() {
        val known = DownloadFormatting.formatProgressSummary(
            bytesDownloaded = (4.2 * 1024 * 1024).toLong(),
            contentLength = (8.5 * 1024 * 1024).toLong(),
            speedBytesPerSec = (1.8 * 1024 * 1024).toLong(),
        )
        assertEquals("4.2 / 8.5 MB • 1.8 MB/s", known)

        val unknownTotal = DownloadFormatting.formatProgressSummary(
            bytesDownloaded = (3.2 * 1024 * 1024).toLong(),
            contentLength = C.LENGTH_UNSET.toLong(),
            speedBytesPerSec = 512L * 1024L,
        )
        assertEquals("3.2 MB • 0.5 MB/s", unknownTotal)

        val lowSpeedKbps = DownloadFormatting.formatProgressSummary(
            bytesDownloaded = (1.0 * 1024 * 1024).toLong(),
            contentLength = (4.0 * 1024 * 1024).toLong(),
            speedBytesPerSec = 48L * 1024L,
        )
        assertEquals("1.0 / 4.0 MB • 48 KB/s", lowSpeedKbps)

        assertEquals(
            "Waiting for network...",
            DownloadFormatting.formatProgressSummary(0L, -1L, 0L, isWaitingForNetwork = true),
        )
        assertEquals(
            "2.0 MB saved • Waiting for network",
            DownloadFormatting.formatProgressSummary(2L * 1024 * 1024, 5L * 1024 * 1024, 0L, isWaitingForNetwork = true),
        )
    }

    @Test
    fun aggregateDownloadTelemetrySummarizesActiveQueuedAndFailedTransfers() {
        assertNull(
            aggregateDownloadTelemetry(
                listOf(
                    OfflineDownloadEntry(
                        contentId = "ytm:done",
                        title = "Done",
                        artist = "A",
                        state = TrackDownloadState.COMPLETED,
                        percent = 100f,
                    ),
                ),
            ),
        )

        val activeSummary = aggregateDownloadTelemetry(
            listOf(
                OfflineDownloadEntry(
                    contentId = "ytm:1",
                    title = "Midnight City",
                    artist = "M83",
                    state = TrackDownloadState.DOWNLOADING,
                    percent = 50f,
                    bytesDownloaded = 2L * 1024 * 1024,
                    contentLength = 4L * 1024 * 1024,
                    speedBytesPerSec = 1_572_864L,
                ),
                OfflineDownloadEntry(
                    contentId = "ytm:2",
                    title = "Instant Crush",
                    artist = "Daft Punk",
                    state = TrackDownloadState.QUEUED,
                    percent = 0f,
                ),
            ),
        )
        assertNotNull(activeSummary)
        assertEquals(1, activeSummary!!.activeCount)
        assertEquals(1, activeSummary.queuedCount)
        assertEquals(0.5f, activeSummary.progressFraction, 0.01f)
        assertEquals("2.0 / 4.0 MB • 1.5 MB/s", activeSummary.detailSummary)
    }

    @Test
    fun freeWaveDownloadServiceNotificationShowsLiveMbSpeedProgressAndActions() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val encoded = FreeWaveDownloadService.encodeRequestMetadata("Blinding Lights", "The Weeknd")
        assertEquals("Blinding Lights" to "The Weeknd", FreeWaveDownloadService.decodeRequestMetadata(encoded, "ytm:x"))

        val tracker = DownloadSpeedTracker()
        val snapT0 = listOf(
            DownloadNotificationItemSnapshot(
                contentId = "ytm:sp_blinding",
                title = "Blinding Lights",
                artist = "The Weeknd",
                state = TrackDownloadState.DOWNLOADING,
                percent = 0f,
                bytesDownloaded = 0L,
                contentLength = 8L * 1024 * 1024,
            ),
        )
        FreeWaveDownloadService.buildRichDownloadNotification(
            context = context,
            items = snapT0,
            notMetRequirements = 0,
            speedTracker = tracker,
            nowMs = 1_000L,
        )

        val snapT1 = listOf(
            DownloadNotificationItemSnapshot(
                contentId = "ytm:sp_blinding",
                title = "Blinding Lights",
                artist = "The Weeknd",
                state = TrackDownloadState.DOWNLOADING,
                percent = 50f,
                bytesDownloaded = 4L * 1024 * 1024,
                contentLength = 8L * 1024 * 1024,
            ),
        )
        val activeNotif = FreeWaveDownloadService.buildRichDownloadNotification(
            context = context,
            items = snapT1,
            notMetRequirements = 0,
            speedTracker = tracker,
            nowMs = 3_000L,
        )
        assertEquals("Downloading Blinding Lights", activeNotif.extras.getString(Notification.EXTRA_TITLE))
        val activeText = activeNotif.extras.getString(Notification.EXTRA_TEXT).orEmpty()
        assertTrue(activeText.contains("4.0 / 8.0 MB"))
        assertTrue(activeText.contains("2.0 MB/s"))
        assertEquals(50, activeNotif.extras.getInt(Notification.EXTRA_PROGRESS))
        assertFalse(activeNotif.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        assertEquals(listOf("Cancel"), activeNotif.actions.map { it.title.toString() })

        val waitingNotif = FreeWaveDownloadService.buildRichDownloadNotification(
            context = context,
            items = listOf(
                DownloadNotificationItemSnapshot(
                    contentId = "ytm:wait_1",
                    title = "Dreams",
                    artist = "Fleetwood Mac",
                    state = TrackDownloadState.QUEUED,
                    percent = 0f,
                    bytesDownloaded = 1L * 1024 * 1024,
                    contentLength = 5L * 1024 * 1024,
                ),
            ),
            notMetRequirements = 1,
            speedTracker = DownloadSpeedTracker(),
            nowMs = 4_000L,
        )
        assertTrue(waitingNotif.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Waiting for network"))
        assertTrue(waitingNotif.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("Waiting for network"))
        assertEquals(listOf("Retry", "Cancel"), waitingNotif.actions.map { it.title.toString() })
    }
}
