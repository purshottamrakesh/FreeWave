package com.freewave.app.playback.source

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

fun interface StreamUrlProber {
    suspend fun isPlayable(url: String, headers: Map<String, String>): Boolean
}

@Singleton
class OkHttpStreamUrlProber @Inject constructor(
    private val okHttpClient: OkHttpClient,
) : StreamUrlProber {

    override suspend fun isPlayable(url: String, headers: Map<String, String>): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val (headCode, totalBytes) = probeRange(url, headers, start = 0L, endInclusive = PROBE_WINDOW_BYTES - 1L)
                if (headCode !in 200..299) {
                    Log.w(TAG, "Stream pre-flight probe failed: HTTP $headCode")
                    return@runCatching false
                }
                // YouTube un-poToken'd IOS/ANDROID URLs allow 0..1 MiB and return HTTP 403 at 1 MiB+.
                // Verify a tiny byte range past the 1 MiB gate whenever the track exceeds 1 MiB.
                if (totalBytes == null || totalBytes > BEYOND_ONE_MIB_END) {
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
        return okHttpClient.newCall(builder.build()).execute().use { resp ->
            val total = ChunkedRangeDataSource.parseContentRangeTotal(resp.headers.toMultimap()) ?: clen
            resp.code to total
        }
    }

    companion object {
        private const val TAG = "OkHttpStreamProber"
        private const val PROBE_WINDOW_BYTES = 1024L
        private const val BEYOND_ONE_MIB_START = 1024L * 1024L
        private const val BEYOND_ONE_MIB_END = BEYOND_ONE_MIB_START + PROBE_WINDOW_BYTES - 1L
    }
}
