package com.freewave.app.playback

import android.app.Application
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.freewave.app.playback.source.OfflineOnlyException
import com.freewave.app.playback.source.StreamUriResolver
import com.freewave.app.playback.source.UnconfiguredYtmStreamProvider
import com.freewave.app.playback.source.YtmResolverNotConfiguredException
import com.freewave.app.playback.source.YtmStreamProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class StreamUriResolverTest {

    @Test
    fun resolvesYtmSchemeAndAssignsStableCacheKey() {
        val provider = object : YtmStreamProvider {
            override suspend fun resolveStreamUri(videoId: String): Uri =
                Uri.parse("https://rr1.example.com/audio?id=$videoId&expire=12345")
        }
        val resolver = StreamUriResolver(provider, isOfflineOnly = { false })

        val input = DataSpec(Uri.parse("ytm://dQw4w9WgXcQ"))
        val resolved = resolver.resolveDataSpec(input)

        assertEquals("https://rr1.example.com/audio?id=dQw4w9WgXcQ&expire=12345", resolved.uri.toString())
        assertEquals("ytm:dQw4w9WgXcQ", resolved.key)
    }

    @Test
    fun localContentAndFileUrisBypassResolutionEvenWhenOfflineOnly() {
        val resolver = StreamUriResolver(UnconfiguredYtmStreamProvider(), isOfflineOnly = { true })

        val contentSpec = DataSpec(Uri.parse("content://media/external/audio/media/99"))
        assertEquals(contentSpec.uri, resolver.resolveDataSpec(contentSpec).uri)

        val fileSpec = DataSpec(Uri.parse("file:///storage/emulated/0/Music/test.flac"))
        assertEquals(fileSpec.uri, resolver.resolveDataSpec(fileSpec).uri)
    }

    @Test(expected = OfflineOnlyException::class)
    fun throwsOfflineOnlyForNetworkUriWhenEnabled() {
        val resolver = StreamUriResolver(UnconfiguredYtmStreamProvider(), isOfflineOnly = { true })
        resolver.resolveDataSpec(DataSpec(Uri.parse("ytm://abc123")))
    }

    @Test(expected = YtmResolverNotConfiguredException::class)
    fun unconfiguredProviderFailsExplicitlyBeforeChunk5() {
        val resolver = StreamUriResolver(UnconfiguredYtmStreamProvider(), isOfflineOnly = { false })
        resolver.resolveDataSpec(DataSpec(Uri.parse("ytm://abc123")))
    }
}
