package com.freewave.app.playback.source

import com.freewave.app.data.remote.ytm.InnerTubeApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import javax.inject.Inject
import javax.inject.Singleton

fun interface AudioFallbackExtractor {
    suspend fun extractCandidates(videoId: String): List<AudioStreamCandidate>
}

/**
 * Fallback audio extractor powered by NewPipeExtractor v0.27.0 + Rhino JS engine for
 * deciphering signature ciphers and `n`-parameter throttling challenges on device.
 */
@Singleton
class NewPipeAudioExtractor @Inject constructor(
    private val downloader: OkHttpNewPipeDownloader,
    private val poTokenSource: PoTokenSource,
    private val innerTubeApi: InnerTubeApi,
) : AudioFallbackExtractor {

    @Volatile
    private var initialized = false

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            NewPipe.init(downloader, Localization.DEFAULT)
            YoutubeStreamExtractor.setPoTokenProvider(
                object : PoTokenProvider {
                    override fun getWebClientPoToken(videoId: String): PoTokenResult? = runBlocking {
                        val bundle = poTokenSource.getPoToken(forceRefresh = false) ?: return@runBlocking null
                        val visitor = bundle.visitorData.ifBlank {
                            innerTubeApi.getOrFetchVisitorData().orEmpty()
                        }
                        if (visitor.isBlank() || bundle.poToken.isBlank()) {
                            null
                        } else {
                            PoTokenResult(visitor, bundle.poToken, bundle.poToken)
                        }
                    }
                },
            )
            initialized = true
        }
    }

    override suspend fun extractCandidates(videoId: String): List<AudioStreamCandidate> =
        withContext(Dispatchers.IO) {
            ensureInitialized()
            val watchUrl = "https://www.youtube.com/watch?v=$videoId"
            val extractor = ServiceList.YouTube.getStreamExtractor(watchUrl)
            extractor.fetchPage()
            mapAudioStreams(extractor.audioStreams)
        }

    companion object {
        fun mapAudioStreams(streams: List<AudioStream>): List<AudioStreamCandidate> =
            streams.mapNotNull { stream ->
                val url = stream.content
                if (!stream.isUrl || url.isNullOrBlank()) return@mapNotNull null
                val delivery = stream.deliveryMethod
                if (delivery != DeliveryMethod.PROGRESSIVE_HTTP) {
                    return@mapNotNull null
                }
                val mime = stream.format?.mimeType
                    ?.takeIf { it.isNotBlank() }
                    ?: stream.codec?.let { codec ->
                        if (codec.contains("opus", ignoreCase = true)) "audio/webm; codecs=\"$codec\""
                        else "audio/mp4; codecs=\"$codec\""
                    }
                    ?: "audio/mp4"
                val kbps = stream.averageBitrate.takeIf { it > 0 }
                    ?: (stream.bitrate / 1000).takeIf { it > 0 }
                    ?: 128
                AudioStreamCandidate(
                    url = url,
                    bitrateKbps = kbps,
                    mimeType = mime,
                    itag = stream.itag.takeIf { it > 0 },
                    expiresAtMs = StreamFormatSelector.extractExpireEpochMs(url),
                    sourceLabel = "NewPipeExtractor",
                    requestHeaders = mapOf("User-Agent" to OkHttpNewPipeDownloader.DEFAULT_USER_AGENT),
                )
            }
    }
}
