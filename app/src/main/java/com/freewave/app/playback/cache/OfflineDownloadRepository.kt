package com.freewave.app.playback.cache

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.PlaceholderDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.remote.spotify.SpotifyTrackItem
import com.freewave.app.data.remote.spotify.toSpotifyTrackEntity
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.data.repository.LibraryRepository
import com.freewave.app.playback.PlaybackTrack
import com.freewave.app.playback.service.FreeWaveDownloadService
import com.freewave.app.playback.source.NetworkResilienceMonitor
import com.freewave.app.playback.toPlaybackTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

internal data class MediaStoreExportTarget(
    val collectionUri: Uri,
    val displayName: String,
    val mimeType: String,
    val relativePath: String,
    val markIsMusic: Boolean,
)

enum class TrackDownloadState {
    NOT_DOWNLOADED,
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED,
}

data class AudioContainerSpec(
    val extension: String,
    val mimeType: String,
)

data class OfflineDownloadEntry(
    val contentId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
    val state: TrackDownloadState,
    val percent: Float = 0f,
    val bytesDownloaded: Long = 0L,
    val contentLength: Long = C.LENGTH_UNSET.toLong(),
    val speedBytesPerSec: Long = 0L,
    val isWaitingForNetwork: Boolean = false,
    val exportedStorageUri: String? = null,
    val trackEntity: TrackEntity? = null,
)

/**
 * Coordinates offline audio downloads at maximum bitrate via Media3 [DownloadManager]
 * AND exports completed tracks into user-visible `Music/FreeWave` phone storage via
 * [MediaStore] so offline tracks appear both inside FreeWave and in the system Files app.
 */
@OptIn(UnstableApi::class)
@Singleton
class OfflineDownloadRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val downloadManager: DownloadManager,
    private val cacheHolder: CacheHolder,
    private val libraryRepository: LibraryRepository,
    private val networkResilienceMonitor: NetworkResilienceMonitor,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val exportMutex = Mutex()
    private val exportingIds = HashSet<String>()
    private val speedTracker = DownloadSpeedTracker()

    private val _downloadsById = MutableStateFlow<Map<String, OfflineDownloadEntry>>(emptyMap())
    val downloadsById: StateFlow<Map<String, OfflineDownloadEntry>> = _downloadsById.asStateFlow()

    private val readOnlyCacheFactory: CacheDataSource.Factory by lazy {
        CacheDataSource.Factory()
            .setCache(cacheHolder.downloadCache)
            .setCacheKeyFactory(cacheHolder.cacheKeyFactory)
            .setUpstreamDataSourceFactory(PlaceholderDataSource.FACTORY)
            .setCacheWriteDataSinkFactory(null)
    }

    init {
        attachListener()
        observeNetworkForResume()
        startProgressTicker()
        refreshSnapshot()
    }

    fun downloadTrack(track: YtmTrackItem) {
        val entity = track.toTrackEntity()
        downloadTrackEntity(entity)
    }

    fun downloadSpotifyTrack(track: SpotifyTrackItem) {
        downloadTrackEntity(track.toSpotifyTrackEntity())
    }

    fun downloadTrackEntity(track: TrackEntity) {
        if (track.source == TrackSource.LOCAL && !track.localUri.isNullOrBlank()) return
        scope.launch {
            libraryRepository.upsertTrack(track)
            val playbackTrack = track.toPlaybackTrack()
            FreeWaveDownloadService.enqueueDownload(context, playbackTrack)
        }
    }

    fun downloadTracks(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        val downloadableTracks = tracks.filter { it.source != TrackSource.LOCAL }
        if (downloadableTracks.isEmpty()) return
        scope.launch {
            libraryRepository.upsertTracks(downloadableTracks)
            downloadableTracks.forEach { entity ->
                FreeWaveDownloadService.enqueueDownload(context, entity.toPlaybackTrack())
            }
        }
    }

    fun downloadPlaybackTrack(track: PlaybackTrack) {
        if (track.isLocal) return
        val isSpotify = track.id.startsWith("spotify:") || !track.spotifyId.isNullOrBlank()
        val entity = TrackEntity(
            id = track.cacheKey,
            source = if (isSpotify) TrackSource.SPOTIFY else TrackSource.YTM,
            ytmVideoId = track.ytmVideoId ?: if (!isSpotify) track.cacheKey.removePrefix("ytm:") else null,
            spotifyId = track.spotifyId ?: if (isSpotify) track.cacheKey.removePrefix("spotify:") else null,
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            artworkUrl = track.artworkUri,
        )
        downloadTrackEntity(entity)
    }

    fun removeDownload(contentId: String) {
        scope.launch {
            FreeWaveDownloadService.removeDownload(context, contentId)
            val existing = libraryRepository.getTrackById(contentId)
            val storedUri = existing?.localUri
            if (existing != null && existing.source != TrackSource.LOCAL && !storedUri.isNullOrBlank()) {
                deleteExportedFile(storedUri)
                libraryRepository.updateTrackLocalUri(contentId, null)
            }
        }
    }

    fun retryDownload(contentId: String) {
        scope.launch {
            val existing = libraryRepository.getTrackById(contentId) ?: return@launch
            FreeWaveDownloadService.enqueueDownload(context, existing.toPlaybackTrack())
        }
    }

    fun retryAllFailedDownloads() {
        retryFailedDownloads()
    }

    fun cancelAllActiveDownloads() {
        val activeIds = _downloadsById.value.values
            .filter { it.state == TrackDownloadState.DOWNLOADING || it.state == TrackDownloadState.QUEUED }
            .map { it.contentId }
        activeIds.forEach { removeDownload(it) }
    }

    private fun attachListener() {
        downloadManager.addListener(
            object : DownloadManager.Listener {
                override fun onInitialized(downloadManager: DownloadManager) {
                    refreshSnapshot()
                }

                override fun onDownloadChanged(
                    downloadManager: DownloadManager,
                    download: Download,
                    finalException: Exception?,
                ) {
                    refreshSnapshot()
                    if (download.state == Download.STATE_COMPLETED) {
                        scope.launch {
                            exportCompletedDownloadToPhoneStorage(download)
                        }
                    }
                }

                override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                    refreshSnapshot()
                }
            },
        )
    }

    private fun observeNetworkForResume() {
        scope.launch {
            var lastEpoch = networkResilienceMonitor.networkEpoch.value
            networkResilienceMonitor.networkEpoch.collect { epoch ->
                if (epoch != lastEpoch) {
                    lastEpoch = epoch
                    if (networkResilienceMonitor.isNetworkAvailable.value) {
                        downloadManager.resumeDownloads()
                        retryFailedDownloads()
                    }
                }
            }
        }
    }

    private fun retryFailedDownloads() {
        val currentMap = _downloadsById.value
        currentMap.values
            .filter { it.state == TrackDownloadState.FAILED }
            .forEach { entry ->
                entry.trackEntity?.let { track ->
                    FreeWaveDownloadService.enqueueDownload(context, track.toPlaybackTrack())
                }
            }
    }

    private fun startProgressTicker() {
        scope.launch {
            while (isActive) {
                val active = downloadManager.currentDownloads.any {
                    it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED
                }
                if (active) {
                    refreshSnapshot()
                    delay(350L)
                } else {
                    delay(2_000L)
                }
            }
        }
    }

    private fun refreshSnapshot() {
        scope.launch {
            val nowMs = System.currentTimeMillis()
            val networkUp = networkResilienceMonitor.isNetworkAvailable.value
            val liveDownloads = downloadManager.currentDownloads.associateBy { it.request.id }
            val mergedById = linkedMapOf<String, Download>()
            liveDownloads.forEach { (id, dl) -> mergedById[id] = dl }
            val cursor = runCatching { downloadManager.downloadIndex.getDownloads() }.getOrNull()
            cursor?.use { c ->
                while (c.moveToNext()) {
                    val download = c.download
                    mergedById.putIfAbsent(download.request.id, download)
                }
            }

            val entries = linkedMapOf<String, OfflineDownloadEntry>()
            for ((id, download) in mergedById) {
                val track = libraryRepository.getTrackById(id)
                val mappedState = when (download.state) {
                    Download.STATE_COMPLETED -> TrackDownloadState.COMPLETED
                    Download.STATE_DOWNLOADING, Download.STATE_RESTARTING -> TrackDownloadState.DOWNLOADING
                    Download.STATE_QUEUED, Download.STATE_STOPPED -> TrackDownloadState.QUEUED
                    Download.STATE_FAILED -> TrackDownloadState.FAILED
                    else -> TrackDownloadState.NOT_DOWNLOADED
                }
                val isWaiting = (mappedState == TrackDownloadState.QUEUED && !networkUp) ||
                    (mappedState == TrackDownloadState.QUEUED && download.stopReason != 0)
                val speedBps = speedTracker.recordSample(
                    contentId = id,
                    state = mappedState,
                    bytesDownloaded = download.bytesDownloaded,
                    nowMs = nowMs,
                )
                val pct = download.percentDownloaded.takeIf { it >= 0f }?.coerceIn(0f, 100f) ?: 0f
                entries[id] = OfflineDownloadEntry(
                    contentId = id,
                    title = track?.title ?: id.removePrefix("ytm:").removePrefix("spotify:"),
                    artist = track?.artist ?: "FreeWave",
                    album = track?.album,
                    artworkUrl = track?.artworkUrl,
                    durationMs = track?.durationMs ?: 0L,
                    state = mappedState,
                    percent = if (mappedState == TrackDownloadState.COMPLETED) 100f else pct,
                    bytesDownloaded = download.bytesDownloaded,
                    contentLength = download.contentLength,
                    speedBytesPerSec = speedBps,
                    isWaitingForNetwork = isWaiting,
                    exportedStorageUri = track?.localUri,
                    trackEntity = track,
                )
                if (mappedState == TrackDownloadState.COMPLETED && track?.localUri.isNullOrBlank()) {
                    scope.launch { exportCompletedDownloadToPhoneStorage(download) }
                }
            }
            _downloadsById.value = entries
        }
    }

    private suspend fun exportCompletedDownloadToPhoneStorage(download: Download) {
        val contentId = download.request.id
        val track = libraryRepository.getTrackById(contentId) ?: return
        if (!track.localUri.isNullOrBlank() && doesUriExist(track.localUri)) {
            return
        }

        val shouldProceed = exportMutex.withLock {
            if (exportingIds.contains(contentId)) {
                false
            } else {
                exportingIds.add(contentId)
                true
            }
        }
        if (!shouldProceed) return

        try {
            val cacheKey = download.request.customCacheKey ?: contentId
            val dataSource = readOnlyCacheFactory.createDataSource()
            val spec = DataSpec.Builder()
                .setUri(download.request.uri)
                .setKey(cacheKey)
                .build()

            var exportedUriString: String? = null
            var tempRawFile: File? = null
            var tempRemuxFile: File? = null
            try {
                dataSource.open(spec)
                val probeBuffer = ByteArray(64)
                val probeRead = readFullyUpTo(dataSource, probeBuffer)
                if (probeRead <= 0) return

                val rawContainer = sniffAudioContainer(probeBuffer.copyOf(probeRead))
                tempRawFile = File.createTempFile("fw_raw_", rawContainer.extension, context.cacheDir)
                FileOutputStream(tempRawFile).use { out ->
                    out.write(probeBuffer, 0, probeRead)
                    val chunk = ByteArray(EXPORT_BUFFER_BYTES)
                    while (true) {
                        val read = dataSource.read(chunk, 0, chunk.size)
                        if (read == C.RESULT_END_OF_INPUT || read < 0) break
                        if (read > 0) out.write(chunk, 0, read)
                    }
                    out.flush()
                }
                runCatching { dataSource.close() }

                var fileToExport: File = tempRawFile
                var exportSpec: AudioContainerSpec = rawContainer
                if (rawContainer.mimeType == "audio/webm" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val candidateOgg = File.createTempFile("fw_ogg_", ".ogg", context.cacheDir)
                    if (remuxWebmOpusToOgg(tempRawFile, candidateOgg) && candidateOgg.length() > 0L) {
                        tempRemuxFile = candidateOgg
                        fileToExport = candidateOgg
                        exportSpec = AudioContainerSpec(extension = ".ogg", mimeType = "audio/ogg")
                    } else {
                        runCatching { candidateOgg.delete() }
                        // Fallback to Matroska audio MIME accepted by Android MediaStore.Audio.Media
                        exportSpec = AudioContainerSpec(extension = ".mka", mimeType = "audio/x-matroska")
                    }
                }

                val fileName = buildSanitizedFileName(
                    artist = track.artist,
                    title = track.title,
                    extension = exportSpec.extension,
                )

                exportedUriString = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    exportFileToMediaStoreApi29Plus(
                        sourceFile = fileToExport,
                        fileName = fileName,
                        mimeType = exportSpec.mimeType,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                    )
                } else {
                    exportFileToLegacyMusicFolder(
                        sourceFile = fileToExport,
                        fileName = fileName,
                    )
                }
            } finally {
                runCatching { dataSource.close() }
                runCatching { tempRawFile?.delete() }
                runCatching { tempRemuxFile?.delete() }
            }

            if (!exportedUriString.isNullOrBlank()) {
                libraryRepository.updateTrackLocalUri(contentId, exportedUriString)
                refreshSnapshot()
            }
        } catch (err: Throwable) {
            Log.w(TAG, "Failed exporting offline track $contentId to phone storage: ${err.message}")
        } finally {
            exportMutex.withLock { exportingIds.remove(contentId) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun remuxWebmOpusToOgg(sourceFile: File, targetOggFile: File): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return false
            val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            if (!mime.contains("opus", ignoreCase = true)) return false

            extractor.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(targetOggFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
            val muxTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val maxInput = runCatching { audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }
                .getOrDefault(256 * 1024)
                .coerceAtLeast(64 * 1024)
            val buffer = ByteBuffer.allocateDirect(maxInput)
            val info = MediaCodec.BufferInfo()
            var packetsWritten = 0
            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(muxTrack, buffer, info)
                packetsWritten++
                extractor.advance()
            }
            muxer.stop()
            muxer.release()
            muxer = null
            packetsWritten > 0
        } catch (err: Throwable) {
            Log.w(TAG, "WebM->OGG lossless remux fallback: ${err.message}")
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportFileToMediaStoreApi29Plus(
        sourceFile: File,
        fileName: String,
        mimeType: String,
        title: String,
        artist: String,
        album: String?,
    ): String? {
        val resolver = context.contentResolver
        val targets = buildMediaStoreExportTargets(fileName = fileName, mimeType = mimeType)
        var targetUri: Uri? = null
        var lastError: Throwable? = null
        for (target in targets) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, target.displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, target.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, target.relativePath)
                if (target.markIsMusic) {
                    put(MediaStore.Audio.Media.TITLE, title)
                    put(MediaStore.Audio.Media.ARTIST, artist)
                    if (!album.isNullOrBlank()) {
                        put(MediaStore.Audio.Media.ALBUM, album)
                    }
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                }
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val inserted = runCatching { resolver.insert(target.collectionUri, values) }
                .onFailure { err ->
                    lastError = err
                    Log.w(TAG, "MediaStore target ${target.mimeType} rejected: ${err.message}")
                }
                .getOrNull()
            if (inserted != null) {
                targetUri = inserted
                break
            }
        }
        val uri = targetUri ?: throw (lastError ?: IllegalStateException("No MediaStore target accepted $mimeType"))
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, EXPORT_BUFFER_BYTES)
                }
                out.flush()
            } ?: throw IllegalStateException("ContentResolver openOutputStream returned null")

            val done = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
            uri.toString()
        } catch (err: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw err
        }
    }

    @Suppress("DEPRECATION")
    private fun exportFileToLegacyMusicFolder(
        sourceFile: File,
        fileName: String,
    ): String {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            ?: File(context.filesDir, "music")
        val targetDir = File(baseDir, "FreeWave").apply { mkdirs() }
        val targetFile = File(targetDir, fileName)
        FileInputStream(sourceFile).use { input ->
            FileOutputStream(targetFile).use { out ->
                input.copyTo(out, EXPORT_BUFFER_BYTES)
                out.flush()
            }
        }
        return Uri.fromFile(targetFile).toString()
    }

    private fun readFullyUpTo(dataSource: CacheDataSource, dst: ByteArray): Int {
        var total = 0
        while (total < dst.size) {
            val read = dataSource.read(dst, total, dst.size - total)
            if (read == C.RESULT_END_OF_INPUT || read < 0) break
            total += read
        }
        return total
    }

    private fun doesUriExist(uriString: String): Boolean = runCatching {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file") {
            uri.path?.let { File(it).exists() } == true
        } else {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }
    }.getOrDefault(false)

    private fun deleteExportedFile(uriString: String) {
        runCatching {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() }
            } else {
                context.contentResolver.delete(uri, null, null)
            }
        }
    }

    companion object {
        private const val TAG = "OfflineDownloadRepo"
        private const val EXPORT_BUFFER_BYTES = 64 * 1024

        internal fun buildMediaStoreExportTargets(
            fileName: String,
            mimeType: String,
        ): List<MediaStoreExportTarget> {
            val musicRelPath = "${Environment.DIRECTORY_MUSIC}/FreeWave"
            val downloadRelPath = "${Environment.DIRECTORY_DOWNLOADS}/FreeWave"
            val baseName = fileName.substringBeforeLast('.')
            return buildList {
                when {
                    mimeType.equals("audio/webm", ignoreCase = true) -> {
                        add(
                            MediaStoreExportTarget(
                                collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                displayName = "$baseName.mka",
                                mimeType = "audio/x-matroska",
                                relativePath = musicRelPath,
                                markIsMusic = true,
                            ),
                        )
                        add(
                            MediaStoreExportTarget(
                                collectionUri = MediaStore.Files.getContentUri("external"),
                                displayName = "$baseName.webm",
                                mimeType = "video/webm",
                                relativePath = musicRelPath,
                                markIsMusic = false,
                            ),
                        )
                    }
                    mimeType.equals("audio/x-matroska", ignoreCase = true) -> {
                        add(
                            MediaStoreExportTarget(
                                collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                displayName = fileName,
                                mimeType = mimeType,
                                relativePath = musicRelPath,
                                markIsMusic = true,
                            ),
                        )
                        add(
                            MediaStoreExportTarget(
                                collectionUri = MediaStore.Files.getContentUri("external"),
                                displayName = "$baseName.webm",
                                mimeType = "video/webm",
                                relativePath = musicRelPath,
                                markIsMusic = false,
                            ),
                        )
                    }
                    else -> {
                        add(
                            MediaStoreExportTarget(
                                collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                displayName = fileName,
                                mimeType = mimeType,
                                relativePath = musicRelPath,
                                markIsMusic = true,
                            ),
                        )
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(
                        MediaStoreExportTarget(
                            collectionUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            displayName = fileName,
                            mimeType = mimeType,
                            relativePath = downloadRelPath,
                            markIsMusic = false,
                        ),
                    )
                }
            }
        }

        fun sniffAudioContainer(header: ByteArray): AudioContainerSpec {
            if (header.size >= 4 &&
                header[0] == 0x1A.toByte() &&
                header[1] == 0x45.toByte() &&
                header[2] == 0xDF.toByte() &&
                header[3] == 0xA3.toByte()
            ) {
                return AudioContainerSpec(extension = ".webm", mimeType = "audio/webm")
            }
            if (header.size >= 8 &&
                header[4] == 'f'.code.toByte() &&
                header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() &&
                header[7] == 'p'.code.toByte()
            ) {
                return AudioContainerSpec(extension = ".m4a", mimeType = "audio/mp4")
            }
            if (header.size >= 4 &&
                header[0] == 'O'.code.toByte() &&
                header[1] == 'g'.code.toByte() &&
                header[2] == 'g'.code.toByte() &&
                header[3] == 'S'.code.toByte()
            ) {
                return AudioContainerSpec(extension = ".ogg", mimeType = "audio/ogg")
            }
            return AudioContainerSpec(extension = ".m4a", mimeType = "audio/mp4")
        }

        fun buildSanitizedFileName(artist: String, title: String, extension: String): String {
            val safeArtist = artist.trim().ifBlank { "FreeWave" }
            val safeTitle = title.trim().ifBlank { "Track" }
            val raw = "$safeArtist - $safeTitle"
                .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), "_")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(88)
            val cleanExt = if (extension.startsWith(".")) extension else ".$extension"
            return "$raw$cleanExt"
        }
    }
}
