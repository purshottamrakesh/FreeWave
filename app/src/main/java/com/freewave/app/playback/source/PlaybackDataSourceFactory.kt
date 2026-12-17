package com.freewave.app.playback.source

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.freewave.app.playback.cache.CacheHolder
import okhttp3.OkHttpClient
import java.io.IOException

/**
 * Routes local URIs (`content://`, `file://`, `android.resource://`) straight to [DefaultDataSource]
 * without duplicating local files into cache, while network/YTM URIs check [CacheHolder.downloadCache]
 * first (read-only), then [CacheHolder.streamCache] (read/write LRU), backed by [ResolvingDataSource]
 * with hot mid-stream HTTP 403/socket failover via [ChunkedRangeDataSource].
 */
@OptIn(UnstableApi::class)
class PlaybackDataSourceFactory(
    context: Context,
    cacheHolder: CacheHolder,
    okHttpClient: OkHttpClient,
    ytmStreamProvider: YtmStreamProvider,
    private val isOfflineOnly: () -> Boolean,
    spotifyAudioBridge: SpotifyAudioBridge? = null,
    onInvalidateSockets: (() -> Unit)? = { okHttpClient.connectionPool.evictAll() },
) : DataSource.Factory {

    private val localDataSourceFactory = DefaultDataSource.Factory(context)
    private val okHttpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)

    private val playbackResolver = StreamUriResolver(
        ytmStreamProvider = ytmStreamProvider,
        isOfflineOnly = isOfflineOnly,
        forceHighQuality = false,
        spotifyAudioBridge = spotifyAudioBridge,
        onInvalidateSockets = onInvalidateSockets,
    )

    private val downloadResolver = StreamUriResolver(
        ytmStreamProvider = ytmStreamProvider,
        isOfflineOnly = isOfflineOnly,
        forceHighQuality = true,
        spotifyAudioBridge = spotifyAudioBridge,
        onInvalidateSockets = onInvalidateSockets,
    )

    private val playbackChunkedFactory: DataSource.Factory = ChunkedRangeDataSource.Factory(
        upstreamFactory = okHttpDataSourceFactory,
        onHotFailover = playbackResolver::hotRefreshResolvedSpec,
    )

    private val downloadChunkedFactory: DataSource.Factory = ChunkedRangeDataSource.Factory(
        upstreamFactory = okHttpDataSourceFactory,
        onHotFailover = downloadResolver::hotRefreshResolvedSpec,
    )

    private val networkUpstreamFactory: DataSource.Factory = ResolvingDataSource.Factory(
        playbackChunkedFactory,
        playbackResolver,
    )

    private val downloadHighQualityUpstreamFactory: DataSource.Factory = ResolvingDataSource.Factory(
        downloadChunkedFactory,
        downloadResolver,
    )

    private val streamCacheFactory: CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cacheHolder.streamCache)
        .setCacheKeyFactory(cacheHolder.cacheKeyFactory)
        .setUpstreamDataSourceFactory(networkUpstreamFactory)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    private val downloadFirstFactory: CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cacheHolder.downloadCache)
        .setCacheKeyFactory(cacheHolder.cacheKeyFactory)
        .setUpstreamDataSourceFactory(streamCacheFactory)
        .setCacheWriteDataSinkFactory(null)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    val downloadUpstreamFactory: DataSource.Factory
        get() = downloadHighQualityUpstreamFactory

    override fun createDataSource(): DataSource = SchemeRoutingDataSource(
        localDelegate = localDataSourceFactory.createDataSource(),
        cachedNetworkDelegate = downloadFirstFactory.createDataSource(),
    )

    private class SchemeRoutingDataSource(
        private val localDelegate: DataSource,
        private val cachedNetworkDelegate: DataSource,
    ) : DataSource {
        private var activeDelegate: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            localDelegate.addTransferListener(transferListener)
            cachedNetworkDelegate.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val delegate = if (StreamUriResolver.isNetworkBackedScheme(dataSpec.uri.scheme)) {
                cachedNetworkDelegate
            } else {
                localDelegate
            }
            activeDelegate = delegate
            return delegate.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val delegate = activeDelegate ?: throw IOException("DataSource is not open")
            return delegate.read(buffer, offset, length)
        }

        override fun getUri(): Uri? = activeDelegate?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            activeDelegate?.responseHeaders ?: emptyMap()

        override fun close() {
            try {
                activeDelegate?.close()
            } finally {
                activeDelegate = null
            }
        }
    }
}
