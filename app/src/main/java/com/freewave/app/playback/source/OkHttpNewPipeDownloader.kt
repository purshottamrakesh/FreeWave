package com.freewave.app.playback.source

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Request as OkHttpRequest

/**
 * Bridges NewPipeExtractor HTTP execution to FreeWave's singleton OkHttp client.
 */
@Singleton
class OkHttpNewPipeDownloader @Inject constructor(
    private val okHttpClient: OkHttpClient,
) : Downloader() {

    override fun execute(request: Request): Response {
        val builder = OkHttpRequest.Builder().url(request.url())
        var contentTypeHeader: String? = null
        var hasUserAgent = false

        for ((headerName, values) in request.headers()) {
            if (headerName.equals("User-Agent", ignoreCase = true)) {
                hasUserAgent = true
            }
            if (headerName.equals("Content-Type", ignoreCase = true)) {
                contentTypeHeader = values.firstOrNull()
            }
            values.forEach { value ->
                builder.addHeader(headerName, value)
            }
        }

        if (!hasUserAgent) {
            builder.header("User-Agent", DEFAULT_USER_AGENT)
        }

        val method = request.httpMethod().uppercase()
        val data = request.dataToSend()
        val mediaType = contentTypeHeader?.toMediaTypeOrNull()

        when (method) {
            "GET" -> builder.get()
            "HEAD" -> builder.head()
            else -> {
                val bodyBytes = data ?: ByteArray(0)
                builder.method(method, bodyBytes.toRequestBody(mediaType))
            }
        }

        okHttpClient.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", request.url())
            }
            val bodyString = response.body.string()
            val latestUrl = response.request.url.toString()
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                bodyString,
                latestUrl,
            )
        }
    }

    companion object {
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:135.0) Gecko/20100101 Firefox/135.0"
    }
}
