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

@OptIn(UnstableApi::class)
class StreamUriResolver(
    private val ytmStreamProvider: YtmStreamProvider,
    private val isOfflineOnly: () -> Boolean,
    private val forceHighQuality: Boolean = false,
) : ResolvingDataSource.Resolver {

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (isOfflineOnly() && isNetworkBackedScheme(uri.scheme)) {
            throw OfflineOnlyException("Offline-only mode is enabled; skipping network URI: $uri")
        }

        if (uri.scheme != YTM_SCHEME) {
            return dataSpec
        }

        val videoId = uri.host?.takeIf { it.isNotBlank() }
            ?: uri.schemeSpecificPart.removePrefix("//").substringBefore('?').takeIf { it.isNotBlank() }
            ?: throw IOException("Invalid ytm URI: $uri")

        val resolved = runBlocking {
            ytmStreamProvider.resolveStream(videoId, forceHighQuality = forceHighQuality)
        }
        val cacheKey = dataSpec.key ?: "ytm:$videoId"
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

        fun isNetworkBackedScheme(scheme: String?): Boolean =
            scheme == YTM_SCHEME || scheme == "http" || scheme == "https"
    }
}
