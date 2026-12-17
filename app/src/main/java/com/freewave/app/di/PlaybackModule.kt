package com.freewave.app.di

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.scheduler.Requirements
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.playback.cache.CacheHolder
import com.freewave.app.playback.source.AndroidPoTokenSource
import com.freewave.app.playback.source.AudioFallbackExtractor
import com.freewave.app.playback.source.HybridYtmStreamProvider
import com.freewave.app.playback.source.NewPipeAudioExtractor
import com.freewave.app.playback.source.OkHttpStreamUrlProber
import com.freewave.app.playback.source.PlaybackDataSourceFactory
import com.freewave.app.playback.source.PoTokenSource
import com.freewave.app.playback.source.SpotifyAudioBridge
import com.freewave.app.playback.source.SpotifyAudioResolver
import com.freewave.app.playback.source.StreamUrlProber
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
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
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

    @Binds
    @Singleton
    abstract fun bindStreamUrlProber(impl: OkHttpStreamUrlProber): StreamUrlProber

    @Binds
    @Singleton
    abstract fun bindSpotifyAudioBridge(impl: SpotifyAudioResolver): SpotifyAudioBridge
}

@Module
@InstallIn(SingletonComponent::class)
object PlaybackModule {

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 12
        }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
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
        spotifyAudioBridge: SpotifyAudioBridge,
        offlineModeState: OfflineModeState,
    ): PlaybackDataSourceFactory {
        return PlaybackDataSourceFactory(
            context = context,
            cacheHolder = cacheHolder,
            okHttpClient = okHttpClient,
            ytmStreamProvider = ytmStreamProvider,
            isOfflineOnly = { offlineModeState.isOfflineOnly },
            spotifyAudioBridge = spotifyAudioBridge,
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
            Executors.newFixedThreadPool(4),
        ).apply {
            maxParallelDownloads = 4
            minRetryCount = 12
            requirements = Requirements(Requirements.NETWORK)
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
