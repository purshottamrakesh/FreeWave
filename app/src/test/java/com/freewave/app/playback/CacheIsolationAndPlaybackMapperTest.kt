package com.freewave.app.playback

import android.app.Application
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.playback.cache.CacheHolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CacheIsolationAndPlaybackMapperTest {

    @Test
    fun streamCacheAndDownloadCacheUseSeparateDirectories() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val holder = CacheHolder(context)
        try {
            assertNotEquals(
                holder.streamCacheDir.canonicalPath,
                holder.downloadCacheDir.canonicalPath,
            )
            assertTrue(holder.streamCacheDir.exists())
            assertTrue(holder.downloadCacheDir.exists())
            // Force lazy initialization of both SimpleCache instances without lock collision
            assertEquals(0L, holder.streamCacheBytes())
            assertEquals(0L, holder.downloadCacheBytes())
            holder.clearStreamCache()
            assertTrue(holder.downloadCacheDir.exists())
        } finally {
            holder.streamCache.release()
            holder.downloadCache.release()
        }
    }

    @Test
    fun trackEntityRoundTripsThroughMediaItemWithCacheKey() {
        val ytmEntity = TrackEntity(
            id = "ytm:xyz789",
            source = TrackSource.YTM,
            ytmVideoId = "xyz789",
            title = "Starlight",
            artist = "Synth Collective",
            album = "Afterhours",
            durationMs = 240_000L,
            artworkUrl = "https://img.example.com/art.jpg",
        )
        val mediaItem = ytmEntity.toPlaybackTrack().toMediaItem()
        assertEquals("ytm:xyz789", mediaItem.mediaId)
        assertEquals("ytm://xyz789", mediaItem.localConfiguration?.uri.toString())
        assertEquals("ytm:xyz789", mediaItem.localConfiguration?.customCacheKey)

        val roundTripped = mediaItem.toPlaybackTrack()
        assertEquals("Starlight", roundTripped.title)
        assertEquals("Synth Collective", roundTripped.artist)
        assertEquals("xyz789", roundTripped.ytmVideoId)
        assertFalse(roundTripped.isLocal)

        val localEntity = TrackEntity(
            id = "local:10",
            source = TrackSource.LOCAL,
            localUri = "content://media/external/audio/media/10",
            title = "Lossless Test",
            artist = "Local Artist",
            durationMs = 180_000L,
        )
        val localItem = localEntity.toPlaybackTrack().toMediaItem()
        assertTrue(localItem.toPlaybackTrack().isLocal)
        assertEquals(null, localItem.localConfiguration?.customCacheKey)
    }

    @Test
    fun repeatModeCyclesAndMapsToPlayerConstants() {
        assertEquals(RepeatMode.ALL, RepeatMode.OFF.next())
        assertEquals(RepeatMode.ONE, RepeatMode.ALL.next())
        assertEquals(RepeatMode.OFF, RepeatMode.ONE.next())

        assertEquals(Player.REPEAT_MODE_ALL, RepeatMode.ALL.toPlayerRepeatMode())
        assertEquals(RepeatMode.ONE, RepeatMode.fromPlayerRepeatMode(Player.REPEAT_MODE_ONE))
    }
}
