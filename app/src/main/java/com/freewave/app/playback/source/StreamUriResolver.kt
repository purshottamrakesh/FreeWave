package com.freewave.app.playback.source

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import kotlinx.coroutines.runBlocking
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedYtmStream(
    val uri: Uri,
    val requestHeaders: Map<String, String> = emptyMap(),
)

/**
 * Resolves `ytm://<videoId>` URIs into playable signed stream URLs on demand.
 * Chunk 5 swaps [UnconfiguredYtmStreamProvider] with InnerTube + NewPipeExtractor.
 */
interface YtmStreamProvider {
    suspend fun resolveStreamUri(videoId: String): Uri

    suspend fun resolveStreamUri(videoId: String, forceHighQuality: Boolean): Uri =
        resolveStreamUri(videoId)

    suspend fun resolveStream(videoId: String, forceHighQuality: Boolean): ResolvedYtmStream =
        ResolvedYtmStream(resolveStreamUri(videoId, forceHighQuality))

    fun invalidate(videoId: String) {}

    fun clearAllCached() {}
}

@Singleton
class UnconfiguredYtmStreamProvider @Inject constructor() : YtmStreamProvider {
    override suspend fun resolveStreamUri(videoId: String): Uri {
        throw YtmResolverNotConfiguredException(
            "YouTube Music stream extraction for '$videoId' is scheduled for Chunk 5.",
        )
    }
}

class YtmResolverNotConfiguredException(message: String) : IOException(message)

class OfflineOnlyException(message: String) : IOException(message)

fun interface SpotifyAudioBridge {
    suspend fun resolveYtmVideoId(
        spotifyId: String,
        titleHint: String?,
        artistHint: String?,
        durationMsHint: Long?,
    ): String?
}

@OptIn(UnstableApi::class)
class StreamUriResolver(
    private val ytmStreamProvider: YtmStreamProvider,
    private val isOfflineOnly: () -> Boolean,
    private val forceHighQuality: Boolean = false,
    private val spotifyAudioBridge: SpotifyAudioBridge? = null,
) : ResolvingDataSource.Resolver {

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (isOfflineOnly() && isNetworkBackedScheme(uri.scheme)) {
            throw OfflineOnlyException("Offline-only mode is enabled; skipping network URI: $uri")
        }

        val (videoId, fallbackCacheKey) = when (uri.scheme) {
            YTM_SCHEME -> {
                val id = uri.host?.takeIf { it.isNotBlank() }
                    ?: uri.schemeSpecificPart.removePrefix("//").substringBefore('?').takeIf { it.isNotBlank() }
                    ?: throw IOException("Invalid ytm URI: $uri")
                id to "ytm:$id"
            }
            SPOTIFY_SCHEME -> {
                val spId = uri.host?.takeIf { it.isNotBlank() }
                    ?: uri.schemeSpecificPart.removePrefix("//").substringBefore('?').takeIf { it.isNotBlank() }
                    ?: throw IOException("Invalid spotify URI: $uri")
                val bridge = spotifyAudioBridge
                    ?: throw IOException("Spotify audio resolver unavailable for $spId")
                val resolvedVideoId = runBlocking {
                    bridge.resolveYtmVideoId(
                        spotifyId = spId,
                        titleHint = uri.getQueryParameter("title"),
                        artistHint = uri.getQueryParameter("artist"),
                        durationMsHint = uri.getQueryParameter("durationMs")?.toLongOrNull(),
                    )
                }?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Unable to resolve audio for Spotify track $spId")
                resolvedVideoId to "spotify:$spId"
            }
            else -> return dataSpec
        }

        val resolved = runBlocking {
            ytmStreamProvider.resolveStream(videoId, forceHighQuality = forceHighQuality)
        }
        val cacheKey = dataSpec.key ?: fallbackCacheKey
        val mergedHeaders = if (resolved.requestHeaders.isEmpty()) {
            dataSpec.httpRequestHeaders
        } else {
            dataSpec.httpRequestHeaders + resolved.requestHeaders
        }
        return dataSpec.buildUpon()
            .setUri(resolved.uri)
            .setKey(cacheKey)
            .setHttpRequestHeaders(mergedHeaders)
            .build()
    }

    companion object {
        const val YTM_SCHEME = "ytm"
        const val SPOTIFY_SCHEME = "spotify"

        fun isNetworkBackedScheme(scheme: String?): Boolean =
            scheme == YTM_SCHEME || scheme == SPOTIFY_SCHEME || scheme == "http" || scheme == "https"
    }
}
