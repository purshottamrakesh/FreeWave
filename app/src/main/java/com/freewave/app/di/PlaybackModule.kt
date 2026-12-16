package com.freewave.app.di

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.DownloadManager
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.playback.cache.CacheHolder
import com.freewave.app.playback.source.AndroidPoTokenSource
import com.freewave.app.playback.source.AudioFallbackExtractor
import com.freewave.app.playback.source.HybridYtmStreamProvider
import com.freewave.app.playback.source.NewPipeAudioExtractor
import com.freewave.app.playback.source.PlaybackDataSourceFactory
import com.freewave.app.playback.source.PoTokenSource
import com.freewave.app.playback.source.YtmStreamProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackBindModule {
    @Binds
    @Singleton
    abstract fun bindYtmStreamProvider(impl: HybridYtmStreamProvider): YtmStreamProvider

    @Binds
    @Singleton
    abstract fun bindPoTokenSource(impl: AndroidPoTokenSource): PoTokenSource

    @Binds
    @Singleton
    abstract fun bindAudioFallbackExtractor(impl: NewPipeAudioExtractor): AudioFallbackExtractor
}

@Module
@InstallIn(SingletonComponent::class)
object PlaybackModule {

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    @Provides
    @Singleton
    fun provideOfflineModeFlag(
        preferencesRepository: PreferencesRepository,
    ): OfflineModeState {
        return OfflineModeState(preferencesRepository)
    }

    @OptIn(UnstableApi::class)
    @Provides
    @Singleton
    fun providePlaybackDataSourceFactory(
        @ApplicationContext context: Context,
        cacheHolder: CacheHolder,
        okHttpClient: OkHttpClient,
        ytmStreamProvider: YtmStreamProvider,
        offlineModeState: OfflineModeState,
    ): PlaybackDataSourceFactory {
        return PlaybackDataSourceFactory(
            context = context,
            cacheHolder = cacheHolder,
            okHttpClient = okHttpClient,
            ytmStreamProvider = ytmStreamProvider,
            isOfflineOnly = { offlineModeState.isOfflineOnly },
        )
    }

    @OptIn(UnstableApi::class)
    @Provides
    @Singleton
    fun provideDownloadManager(
        @ApplicationContext context: Context,
        cacheHolder: CacheHolder,
        playbackDataSourceFactory: PlaybackDataSourceFactory,
    ): DownloadManager {
        return DownloadManager(
            context,
            cacheHolder.downloadDatabaseProvider,
            cacheHolder.downloadCache,
            playbackDataSourceFactory.downloadUpstreamFactory,
            Executors.newFixedThreadPool(3),
        ).apply {
            maxParallelDownloads = 3
        }
    }
}

class OfflineModeState(preferencesRepository: PreferencesRepository) {
    private val offlineOnly = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val isOfflineOnly: Boolean
        get() = offlineOnly.get()

    init {
        scope.launch {
            preferencesRepository.preferences
                .map { it.offlineOnly }
                .distinctUntilChanged()
                .collect { offlineOnly.set(it) }
        }
    }
}
