package com.freewave.app.di

import com.freewave.app.data.preferences.SecureTokenVault
import com.freewave.app.data.preferences.TokenCredentialStore
import com.freewave.app.data.remote.ytm.InnerTubeApi
import com.freewave.app.data.remote.ytm.InnerTubeClient
import com.freewave.app.data.remote.ytm.InnerTubeParsers
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkBindModule {
    @Binds
    @Singleton
    abstract fun bindInnerTubeApi(impl: InnerTubeClient): InnerTubeApi

    @Binds
    @Singleton
    abstract fun bindTokenCredentialStore(impl: SecureTokenVault): TokenCredentialStore
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideHttpClient(okHttpClient: OkHttpClient): HttpClient = HttpClient(OkHttp) {
        engine {
            preconfigured = okHttpClient
        }
        install(ContentNegotiation) {
            json(InnerTubeParsers.json)
        }
        expectSuccess = false
    }
}
