package com.freewave.app.playback.source

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Splits open-ended YouTube CDN (`googlevideo.com`) reads into bounded HTTP byte-range chunks
 * ([DEFAULT_CHUNK_SIZE_BYTES]), avoiding YouTube CDN HTTP 403 rejections on open-ended GET/range
 * requests while accelerating transfer throughput and surviving mid-stream Wi-Fi <-> 5G handoffs.
 */
@OptIn(UnstableApi::class)
class ChunkedRangeDataSource(
    private val upstream: DataSource,
    private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
) : DataSource {

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedRangeDataSource(
            upstream = upstreamFactory.createDataSource(),
            chunkSizeBytes = chunkSizeBytes,
        )
    }

    private var baseSpec: DataSpec? = null
    private var passthroughMode: Boolean = false
    private var useQueryRangeParam: Boolean = false
    private var currentPosition: Long = 0L
    private var requestedRemaining: Long = C.LENGTH_UNSET.toLong()
    private var totalKnownBytes: Long = C.LENGTH_UNSET.toLong()
    private var chunkOpen: Boolean = false
    private var currentChunkBytesRead: Long = 0L
    private var currentChunkRequestedLen: Long = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        baseSpec = dataSpec
        currentPosition = dataSpec.position.coerceAtLeast(0L)
        requestedRemaining = dataSpec.length

        val isGoogleVideo = dataSpec.uri.host?.contains("googlevideo.com", ignoreCase = true) == true
        val clen = if (isGoogleVideo) extractClenBytes(dataSpec.uri) else null
        totalKnownBytes = clen ?: C.LENGTH_UNSET.toLong()
        useQueryRangeParam = isGoogleVideo && clen != null && clen > 0L

        val alreadySmallBounded = dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.length <= chunkSizeBytes
        passthroughMode = !isGoogleVideo || (!useQueryRangeParam && alreadySmallBounded)

        if (passthroughMode) {
            chunkOpen = true
            return upstream.open(dataSpec)
        }

        openNextChunk()
        return when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            totalKnownBytes > 0L -> (totalKnownBytes - currentPosition).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (passthroughMode) {
            return upstream.read(buffer, offset, length)
        }

        while (true) {
            if (!chunkOpen) {
                if (!hasMoreBytesToFetch()) {
                    return C.RESULT_END_OF_INPUT
                }
                val opened = openNextChunk()
                if (!opened) {
                    return C.RESULT_END_OF_INPUT
                }
            }

            val bytesRead = upstream.read(buffer, offset, length)
            if (bytesRead > 0) {
                currentPosition += bytesRead
                currentChunkBytesRead += bytesRead
                if (requestedRemaining != C.LENGTH_UNSET.toLong()) {
                    requestedRemaining = (requestedRemaining - bytesRead).coerceAtLeast(0L)
                }
                return bytesRead
            }

            if (bytesRead == C.RESULT_END_OF_INPUT) {
                val exhaustedEarly = currentChunkBytesRead == 0L ||
                    (totalKnownBytes <= 0L && currentChunkBytesRead < currentChunkRequestedLen)
                closeCurrentChunkQuietly()
                if (exhaustedEarly || !hasMoreBytesToFetch()) {
                    return C.RESULT_END_OF_INPUT
                }
            } else {
                return bytesRead
            }
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: baseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        baseSpec = null
        closeCurrentChunkQuietly()
    }

    private fun hasMoreBytesToFetch(): Boolean {
        if (requestedRemaining == 0L) return false
        if (totalKnownBytes > 0L && currentPosition >= totalKnownBytes) return false
        return true
    }

    private fun openNextChunk(): Boolean {
        val spec = baseSpec ?: throw IOException("DataSpec is missing")
        var len = chunkSizeBytes
        if (requestedRemaining != C.LENGTH_UNSET.toLong()) {
            len = minOf(len, requestedRemaining)
        }
        if (totalKnownBytes > 0L) {
            val remainingInFile = (totalKnownBytes - currentPosition).coerceAtLeast(0L)
            if (remainingInFile == 0L) return false
            len = minOf(len, remainingInFile)
        }
        if (len <= 0L) return false

        val chunkSpec = if (useQueryRangeParam) {
            val endInclusive = currentPosition + len - 1L
            val rangedUri = Uri.parse(withQueryRange(spec.uri.toString(), currentPosition, endInclusive))
            spec.buildUpon()
                .setUri(rangedUri)
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET.toLong())
                .setFlags(spec.flags or DataSpec.FLAG_ALLOW_GZIP)
                .build()
        } else {
            spec.buildUpon()
                .setPosition(currentPosition)
                .setLength(len)
                .setFlags(spec.flags or DataSpec.FLAG_ALLOW_GZIP)
                .build()
        }

        try {
            upstream.open(chunkSpec)
        } catch (httpErr: HttpDataSource.InvalidResponseCodeException) {
            Log.w(
                TAG,
                "HTTP ${httpErr.responseCode} on ${chunkSpec.uri.host} pos=${chunkSpec.position} len=${chunkSpec.length}",
            )
            throw httpErr
        }
        chunkOpen = true
        currentChunkBytesRead = 0L
        currentChunkRequestedLen = len

        if (totalKnownBytes <= 0L) {
            parseContentRangeTotal(upstream.responseHeaders)?.let { total ->
                totalKnownBytes = total
            }
        }
        return true
    }

    private fun closeCurrentChunkQuietly() {
        if (chunkOpen) {
            chunkOpen = false
            try {
                upstream.close()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val TAG = "ChunkedRangeDataSource"
        const val DEFAULT_CHUNK_SIZE_BYTES = 512L * 1024L

        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE)
        private val QUERY_RANGE_REGEX = Regex("""([?&])range=[^&]*&?""")
        private val QUERY_CLEN_REGEX = Regex("""[?&]clen=(\d+)""")

        fun extractClenBytes(uri: Uri): Long? =
            runCatching { uri.getQueryParameter("clen")?.toLongOrNull() }.getOrNull()
                ?: extractClenFromString(uri.toString())

        fun extractClenFromString(url: String): Long? =
            QUERY_CLEN_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }

        fun withQueryRange(url: String, start: Long, endInclusive: Long): String {
            val cleaned = QUERY_RANGE_REGEX.replace(url) { match ->
                when {
                    match.value.startsWith("?") && match.value.endsWith("&") -> "?"
                    match.value.startsWith("&") && match.value.endsWith("&") -> "&"
                    else -> ""
                }
            }.trimEnd('&', '?')
            val sep = if (cleaned.contains('?')) '&' else '?'
            return "$cleaned${sep}range=$start-$endInclusive"
        }

        fun parseContentRangeTotal(headers: Map<String, List<String>>): Long? {
            val value = headers.entries
                .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                ?.value
                ?.firstOrNull()
                ?: return null
            val match = CONTENT_RANGE_REGEX.find(value) ?: return null
            return match.groupValues[1].toLongOrNull()
        }
    }
}
