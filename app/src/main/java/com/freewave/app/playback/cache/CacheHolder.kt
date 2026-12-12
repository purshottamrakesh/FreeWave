package com.freewave.app.playback.cache

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Holds strictly isolated Media3 cache directories:
 * - [streamCache] uses LRU eviction inside cacheDir for ephemeral streaming chunks.
 * - [downloadCache] uses [NoOpCacheEvictor] inside filesDir so offline downloads are never evicted.
 */
@OptIn(UnstableApi::class)
@Singleton
class CacheHolder @Inject constructor(
    @ApplicationContext context: Context,
) {
    val streamCacheDir: File = File(context.cacheDir, STREAM_CACHE_DIR).apply { mkdirs() }
    val downloadCacheDir: File = File(context.filesDir, DOWNLOAD_CACHE_DIR).apply { mkdirs() }

    private val streamDbProvider = StandaloneDatabaseProvider(context)
    private val downloadDbProvider = StandaloneDatabaseProvider(context)

    val cacheKeyFactory: CacheKeyFactory = CacheKeyFactory { dataSpec: DataSpec ->
        dataSpec.key ?: dataSpec.uri.toString()
    }

    val streamCache: SimpleCache by lazy {
        SimpleCache(
            streamCacheDir,
            LeastRecentlyUsedCacheEvictor(DEFAULT_STREAM_CACHE_BYTES),
            streamDbProvider,
        )
    }

    val downloadCache: SimpleCache by lazy {
        SimpleCache(
            downloadCacheDir,
            NoOpCacheEvictor(),
            downloadDbProvider,
        )
    }

    val downloadDatabaseProvider: StandaloneDatabaseProvider
        get() = downloadDbProvider

    fun streamCacheBytes(): Long = streamCache.cacheSpace

    fun downloadCacheBytes(): Long = downloadCache.cacheSpace

    fun clearStreamCache() {
        streamCache.keys.toList().forEach { key ->
            streamCache.removeResource(key)
        }
    }

    companion object {
        const val STREAM_CACHE_DIR = "stream_cache"
        const val DOWNLOAD_CACHE_DIR = "offline_downloads"
        const val DEFAULT_STREAM_CACHE_BYTES = 1024L * 1024L * 1024L
    }
}
