package com.freewave.app.update

import android.content.Context
import com.freewave.app.playback.cache.DownloadSpeedTracker
import com.freewave.app.playback.cache.TrackDownloadState
import com.freewave.app.playback.source.NetworkResilienceMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resumable HTTPS `.apk` downloader using HTTP `Range` requests synced with
 * [NetworkResilienceMonitor], preserving already-downloaded bytes across `Wi-Fi <-> 5G+`
 * drops and verifying SHA-256 integrity before exposing the update APK.
 */
@Singleton
class ResumableApkDownloader @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val networkResilienceMonitor: NetworkResilienceMonitor,
) {
    sealed interface DownloadEvent {
        data class Progress(
            val downloadedBytes: Long,
            val totalBytes: Long,
            val speedBytesPerSec: Long,
        ) : DownloadEvent

        data class WaitingForNetwork(
            val downloadedBytes: Long,
            val totalBytes: Long,
        ) : DownloadEvent

        data object Verifying : DownloadEvent
    }

    suspend fun downloadWithResume(
        context: Context,
        release: AppReleaseInfo,
        targetDir: File = File(context.filesDir, "updates"),
        onEvent: (DownloadEvent) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!release.apkDownloadUrl.startsWith("https://", ignoreCase = true)) {
            return@withContext Result.failure(SecurityException("Insecure update URL rejected"))
        }

        targetDir.mkdirs()
        val safeVer = release.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val finalFile = File(targetDir, "FreeWave-$safeVer.apk")
        val partFile = File(targetDir, "FreeWave-$safeVer.apk.part")

        if (finalFile.exists() && finalFile.length() > 0L) {
            val expectedSha = release.expectedSha256Hex
            val existingValid = if (!expectedSha.isNullOrBlank()) {
                GitHubReleaseParser.verifyFileSha256(finalFile, expectedSha)
            } else {
                release.apkSizeBytes <= 0L || finalFile.length() == release.apkSizeBytes
            }
            if (existingValid) {
                return@withContext Result.success(finalFile)
            }
            finalFile.delete()
        }

        val speedTracker = DownloadSpeedTracker()
        val contentKey = "apk:${release.versionName}"
        var retryCount = 0

        while (true) {
            currentCoroutineContext().ensureActive()
            var existingBytes = if (partFile.exists()) partFile.length() else 0L

            if (release.apkSizeBytes > 0L && existingBytes == release.apkSizeBytes) {
                break
            }

            if (!networkResilienceMonitor.isNetworkAvailable.value) {
                onEvent(DownloadEvent.WaitingForNetwork(existingBytes, release.apkSizeBytes))
                networkResilienceMonitor.isNetworkAvailable.first { it }
            }

            val reqBuilder = Request.Builder()
                .url(release.apkDownloadUrl)
                .get()
            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }

            val call = okHttpClient.newCall(reqBuilder.build())
            try {
                var finishedTransfer = false
                call.execute().use { resp ->
                    when (resp.code) {
                        200 -> {
                            existingBytes = 0L
                            val body = resp.body
                            val reportedTotal = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
                            finishedTransfer = streamBodyToFile(
                                stream = body.byteStream(),
                                file = partFile,
                                append = false,
                                initialBytes = 0L,
                                totalBytes = reportedTotal,
                                contentKey = contentKey,
                                speedTracker = speedTracker,
                                onEvent = onEvent,
                            )
                        }
                        206 -> {
                            val contentRange = resp.header("Content-Range")
                            val rangeStart = parseContentRangeStart(contentRange)
                            val rangeTotal = parseContentRangeTotal(contentRange)
                            val append = rangeStart != null && rangeStart == existingBytes && existingBytes > 0L
                            val startAt = if (append) existingBytes else 0L
                            val body = resp.body
                            val fallbackTotal = body.contentLength().takeIf { it > 0L }?.let { startAt + it }
                                ?: release.apkSizeBytes
                            val totalBytes = rangeTotal ?: fallbackTotal
                            finishedTransfer = streamBodyToFile(
                                stream = body.byteStream(),
                                file = partFile,
                                append = append,
                                initialBytes = startAt,
                                totalBytes = totalBytes,
                                contentKey = contentKey,
                                speedTracker = speedTracker,
                                onEvent = onEvent,
                            )
                        }
                        416 -> {
                            val totalFromHeader = parseContentRangeTotal(resp.header("Content-Range"))
                                ?: release.apkSizeBytes
                            if (totalFromHeader > 0L && existingBytes >= totalFromHeader) {
                                finishedTransfer = true
                            } else {
                                partFile.delete()
                            }
                        }
                        else -> {
                            return@withContext Result.failure(
                                IOException("Update server returned HTTP ${resp.code}"),
                            )
                        }
                    }
                }
                if (finishedTransfer) break
            } catch (ce: CancellationException) {
                runCatching { call.cancel() }
                throw ce
            } catch (ioErr: IOException) {
                runCatching { call.cancel() }
                okHttpClient.connectionPool.evictAll()
                retryCount++
                val savedNow = if (partFile.exists()) partFile.length() else 0L
                if (retryCount > MAX_NETWORK_RETRIES) {
                    return@withContext Result.failure(
                        IOException("Update download interrupted after $MAX_NETWORK_RETRIES retries: ${ioErr.message}", ioErr),
                    )
                }
                onEvent(DownloadEvent.WaitingForNetwork(savedNow, release.apkSizeBytes))
                if (!networkResilienceMonitor.isNetworkAvailable.value) {
                    networkResilienceMonitor.isNetworkAvailable.first { it }
                } else {
                    delay(RETRY_BACKOFF_MS)
                }
            }
        }

        onEvent(DownloadEvent.Verifying)
        val expectedSha = release.expectedSha256Hex
        if (!expectedSha.isNullOrBlank()) {
            val verified = GitHubReleaseParser.verifyFileSha256(partFile, expectedSha)
            if (!verified) {
                partFile.delete()
                return@withContext Result.failure(
                    SecurityException("APK SHA-256 checksum verification failed; partial update deleted."),
                )
            }
        }

        if (finalFile.exists()) finalFile.delete()
        val moved = partFile.renameTo(finalFile)
        if (!moved) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
        Result.success(finalFile)
    }

    private suspend fun streamBodyToFile(
        stream: java.io.InputStream,
        file: File,
        append: Boolean,
        initialBytes: Long,
        totalBytes: Long,
        contentKey: String,
        speedTracker: DownloadSpeedTracker,
        onEvent: (DownloadEvent) -> Unit,
    ): Boolean {
        val ctx = currentCoroutineContext()
        var currentBytes = initialBytes
        var lastEmitAt = 0L
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        FileOutputStream(file, append).use { out ->
            stream.use { input ->
                while (true) {
                    ctx.ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    currentBytes += read
                    val now = System.currentTimeMillis()
                    if (now - lastEmitAt >= PROGRESS_EMIT_INTERVAL_MS) {
                        lastEmitAt = now
                        val speed = speedTracker.recordSample(
                            contentId = contentKey,
                            state = TrackDownloadState.DOWNLOADING,
                            bytesDownloaded = currentBytes,
                            nowMs = now,
                        )
                        onEvent(DownloadEvent.Progress(currentBytes, totalBytes, speed))
                    }
                }
            }
            out.flush()
        }

        val finalSpeed = speedTracker.recordSample(
            contentId = contentKey,
            state = TrackDownloadState.DOWNLOADING,
            bytesDownloaded = currentBytes,
            nowMs = System.currentTimeMillis(),
        )
        onEvent(DownloadEvent.Progress(currentBytes, totalBytes, finalSpeed))
        return totalBytes <= 0L || currentBytes >= totalBytes
    }

    companion object {
        private const val MAX_NETWORK_RETRIES = 8
        private const val RETRY_BACKOFF_MS = 750L
        private const val STREAM_BUFFER_BYTES = 32 * 1024
        private const val PROGRESS_EMIT_INTERVAL_MS = 220L

        private val CONTENT_RANGE_START_REGEX = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
        private val CONTENT_RANGE_TOTAL_REGEX = Regex("""bytes\s+(?:\d+-\d+|\*)/(\d+)""", RegexOption.IGNORE_CASE)

        internal fun parseContentRangeStart(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            return CONTENT_RANGE_START_REGEX.find(header)?.groupValues?.getOrNull(1)?.toLongOrNull()
        }

        internal fun parseContentRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            return CONTENT_RANGE_TOTAL_REGEX.find(header)?.groupValues?.getOrNull(1)?.toLongOrNull()
        }
    }
}
