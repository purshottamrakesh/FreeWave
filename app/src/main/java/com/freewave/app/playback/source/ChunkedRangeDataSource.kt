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
 * requests while performing hot mid-stream 403/socket failover across `Wi-Fi <-> 5G` switches.
 */
@OptIn(UnstableApi::class)
class ChunkedRangeDataSource(
    private val upstream: DataSource,
    private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
    private val onHotFailover: ((failedSpec: DataSpec, failedHttpCode: Int) -> DataSpec?)? = null,
) : DataSource {

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
        private val onHotFailover: ((failedSpec: DataSpec, failedHttpCode: Int) -> DataSpec?)? = null,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedRangeDataSource(
            upstream = upstreamFactory.createDataSource(),
            chunkSizeBytes = chunkSizeBytes,
            onHotFailover = onHotFailover,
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
    private var hotFailoverCount: Int = 0

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        hotFailoverCount = 0
        currentPosition = dataSpec.position.coerceAtLeast(0L)
        requestedRemaining = dataSpec.length
        configureForSpec(dataSpec)

        if (passthroughMode) {
            return openPassthroughWithFailover(dataSpec)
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

            val bytesRead = try {
                upstream.read(buffer, offset, length)
            } catch (ioErr: IOException) {
                if (ioErr !is OfflineOnlyException && tryHotFailoverForChunk(httpCodeFrom(ioErr))) {
                    continue
                }
                throw ioErr
            }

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

    private fun configureForSpec(spec: DataSpec) {
        baseSpec = spec
        val isGoogleVideo = spec.uri.host?.contains("googlevideo.com", ignoreCase = true) == true
        val clen = if (isGoogleVideo) extractClenBytes(spec.uri) else null
        totalKnownBytes = clen ?: C.LENGTH_UNSET.toLong()
        useQueryRangeParam = isGoogleVideo && clen != null && clen > 0L

        val alreadySmallBounded = requestedRemaining != C.LENGTH_UNSET.toLong() &&
            requestedRemaining <= chunkSizeBytes
        passthroughMode = !isGoogleVideo || (!useQueryRangeParam && alreadySmallBounded)
    }

    private fun openPassthroughWithFailover(initialSpec: DataSpec): Long {
        while (true) {
            try {
                chunkOpen = true
                return upstream.open(baseSpec ?: initialSpec)
            } catch (ioErr: IOException) {
                chunkOpen = false
                runCatching { upstream.close() }
                val httpCode = httpCodeFrom(ioErr)
                if (ioErr !is OfflineOnlyException &&
                    (httpCode in RECOVERABLE_HTTP_CODES || httpCode == 0) &&
                    tryHotFailover(httpCode)
                ) {
                    val refreshed = baseSpec!!
                    configureForSpec(refreshed)
                    if (!passthroughMode) {
                        openNextChunk()
                        return when {
                            initialSpec.length != C.LENGTH_UNSET.toLong() -> initialSpec.length
                            totalKnownBytes > 0L -> (totalKnownBytes - currentPosition).coerceAtLeast(0L)
                            else -> C.LENGTH_UNSET.toLong()
                        }
                    }
                    baseSpec = refreshed.buildUpon()
                        .setPosition(currentPosition)
                        .setLength(requestedRemaining)
                        .build()
                    continue
                }
                throw ioErr
            }
        }
    }

    private fun hasMoreBytesToFetch(): Boolean {
        if (requestedRemaining == 0L) return false
        if (totalKnownBytes > 0L && currentPosition >= totalKnownBytes) return false
        return true
    }

    private fun openNextChunk(): Boolean {
        while (true) {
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
                chunkOpen = true
                currentChunkBytesRead = 0L
                currentChunkRequestedLen = len

                if (totalKnownBytes <= 0L) {
                    parseContentRangeTotal(upstream.responseHeaders)?.let { total ->
                        totalKnownBytes = total
                    }
                }
                return true
            } catch (httpErr: HttpDataSource.InvalidResponseCodeException) {
                Log.w(
                    TAG,
                    "HTTP ${httpErr.responseCode} on ${chunkSpec.uri.host} pos=${chunkSpec.position} len=${chunkSpec.length}",
                )
                runCatching { upstream.close() }
                if (httpErr.responseCode in RECOVERABLE_HTTP_CODES &&
                    tryHotFailover(httpErr.responseCode)
                ) {
                    continue
                }
                throw httpErr
            } catch (ioErr: IOException) {
                runCatching { upstream.close() }
                if (ioErr !is OfflineOnlyException && tryHotFailover(0)) {
                    continue
                }
                throw ioErr
            }
        }
    }

    private fun tryHotFailoverForChunk(httpCode: Int): Boolean {
        closeCurrentChunkQuietly()
        if (httpCode != 0 && httpCode !in RECOVERABLE_HTTP_CODES) return false
        return tryHotFailover(httpCode)
    }

    private fun tryHotFailover(httpCode: Int): Boolean {
        val currentBase = baseSpec ?: return false
        val failoverHandler = onHotFailover ?: return false
        if (hotFailoverCount >= MAX_HOT_FAILOVER_ATTEMPTS) return false
        hotFailoverCount++

        val refreshed = runCatching { failoverHandler(currentBase, httpCode) }.getOrNull() ?: return false
        Log.i(TAG, "Hot stream failover #$hotFailoverCount succeeded at byte $currentPosition (http=$httpCode)")
        configureForSpec(refreshed)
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

    private fun httpCodeFrom(ioErr: IOException): Int =
        (ioErr as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: 0

    companion object {
        private const val TAG = "ChunkedRangeDataSource"
        const val DEFAULT_CHUNK_SIZE_BYTES = 512L * 1024L
        const val MAX_HOT_FAILOVER_ATTEMPTS = 2
        private val RECOVERABLE_HTTP_CODES = setOf(403, 404, 410)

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
