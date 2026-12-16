package com.freewave.app.playback.source

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Resilient Media3 retry policy designed for mobile Wi-Fi <-> cellular transitions:
 * retries transient IO failures AND HTTP 403/404/410/416 (triggered when an IP-bound
 * YouTube CDN URL rejects requests after a network handoff), invoking [onRetryRequiringRefresh]
 * so the caller can evict stale sockets/cached stream URLs before the next open().
 */
@OptIn(UnstableApi::class)
class FreeWaveLoadErrorHandlingPolicy(
    private val onRetryRequiringRefresh: (uri: String, isHttpForbiddenOrExpired: Boolean) -> Unit,
) : DefaultLoadErrorHandlingPolicy(MAX_RETRY_COUNT) {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val error = loadErrorInfo.exception
        if (error is OfflineOnlyException || error is ParserException || error is FileNotFoundException) {
            return C.TIME_UNSET
        }
        if (loadErrorInfo.errorCount > MAX_RETRY_COUNT) {
            return C.TIME_UNSET
        }

        val httpCode = (error as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        val isForbiddenOrExpired = httpCode == 403 || httpCode == 404 || httpCode == 410 || httpCode == 416

        onRetryRequiringRefresh(
            loadErrorInfo.loadEventInfo.uri.toString(),
            isForbiddenOrExpired,
        )

        return ((loadErrorInfo.errorCount - 1) * 650L + 350L).coerceAtMost(4_000L)
    }

    override fun isEligibleForFallback(exception: IOException): Boolean {
        val httpCode = (exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        return httpCode == 403 || httpCode == 404 || httpCode == 410 || super.isEligibleForFallback(exception)
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = MAX_RETRY_COUNT

    companion object {
        const val MAX_RETRY_COUNT = 8
    }
}
