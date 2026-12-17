package com.freewave.app.playback.source

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

fun interface StreamUrlProber {
    suspend fun isPlayable(url: String, headers: Map<String, String>): Boolean
}

@Singleton
class OkHttpStreamUrlProber @Inject constructor(
    okHttpClient: OkHttpClient,
) : StreamUrlProber {

    private val probeClient: OkHttpClient = okHttpClient.newBuilder()
        .callTimeout(PROBE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    override suspend fun isPlayable(url: String, headers: Map<String, String>): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val urlClen = ChunkedRangeDataSource.extractClenFromString(url)
                if (urlClen != null && urlClen > BEYOND_ONE_MIB_END) {
                    // When clen exceeds 1 MiB, fire head (0..1023) and 1 MiB gate probes concurrently
                    // to halve verification latency from 2 sequential RTTs to 1 RTT.
                    coroutineScope {
                        val headDeferred = async {
                            runCatching {
                                probeRange(url, headers, start = 0L, endInclusive = PROBE_WINDOW_BYTES - 1L)
                            }.getOrElse { -1 to null }
                        }
                        val beyondDeferred = async {
                            runCatching {
                                probeRange(url, headers, start = BEYOND_ONE_MIB_START, endInclusive = BEYOND_ONE_MIB_END)
                            }.getOrElse { -1 to null }
                        }
                        val (headCode, _) = headDeferred.await()
                        val (beyondCode, _) = beyondDeferred.await()
                        if (headCode !in 200..299) {
                            Log.w(TAG, "Stream pre-flight probe failed: HTTP $headCode")
                            return@coroutineScope false
                        }
                        if (beyondCode !in 200..299 && beyondCode != 416) {
                            Log.w(TAG, "Stream pre-flight probe failed past 1 MiB gate: HTTP $beyondCode")
                            return@coroutineScope false
                        }
                        true
                    }
                } else {
                    val (headCode, totalBytes) = probeRange(url, headers, start = 0L, endInclusive = PROBE_WINDOW_BYTES - 1L)
                    if (headCode !in 200..299) {
                        Log.w(TAG, "Stream pre-flight probe failed: HTTP $headCode")
                        return@runCatching false
                    }
                    // YouTube un-poToken'd IOS/ANDROID URLs allow 0..1 MiB and return HTTP 403 at 1 MiB+.
                    // Verify a tiny byte range past the 1 MiB gate whenever the track exceeds 1 MiB.
                    val effectiveTotal = totalBytes ?: urlClen
                    if (effectiveTotal == null || effectiveTotal > BEYOND_ONE_MIB_END) {
                        val (beyondCode, _) = probeRange(
                            url = url,
                            headers = headers,
                            start = BEYOND_ONE_MIB_START,
                            endInclusive = BEYOND_ONE_MIB_END,
                        )
                        if (beyondCode !in 200..299 && beyondCode != 416) {
                            Log.w(TAG, "Stream pre-flight probe failed past 1 MiB gate: HTTP $beyondCode")
                            return@runCatching false
                        }
                    }
                    true
                }
            }.onFailure { err ->
                Log.w(TAG, "Stream pre-flight probe error: ${err.message}")
            }.getOrDefault(false)
        }

    private fun probeRange(
        url: String,
        headers: Map<String, String>,
        start: Long,
        endInclusive: Long,
    ): Pair<Int, Long?> {
        val clen = ChunkedRangeDataSource.extractClenFromString(url)
        val useQueryRange = url.contains("googlevideo.com", ignoreCase = true) && clen != null
        val targetUrl = if (useQueryRange) {
            ChunkedRangeDataSource.withQueryRange(url, start, endInclusive)
        } else {
            url
        }
        val builder = Request.Builder()
            .url(targetUrl)
            .get()
        if (!useQueryRange) {
            builder.header("Range", "bytes=$start-$endInclusive")
        }
        headers.forEach { (k, v) -> builder.header(k, v) }
        return probeClient.newCall(builder.build()).execute().use { resp ->
            val total = ChunkedRangeDataSource.parseContentRangeTotal(resp.headers.toMultimap()) ?: clen
            resp.code to total
        }
    }

    companion object {
        private const val TAG = "OkHttpStreamProber"
        private const val PROBE_CALL_TIMEOUT_SECONDS = 4L
        private const val PROBE_WINDOW_BYTES = 1024L
        private const val BEYOND_ONE_MIB_START = 1024L * 1024L
        private const val BEYOND_ONE_MIB_END = BEYOND_ONE_MIB_START + PROBE_WINDOW_BYTES - 1L
    }
}
