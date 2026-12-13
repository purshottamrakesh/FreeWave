package com.freewave.app.playback

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalAudioMetadataReader @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val artworkDir: File by lazy {
        File(context.filesDir, "artwork").apply { mkdirs() }
    }

    suspend fun readTracks(uris: List<Uri>): List<TrackEntity> = withContext(Dispatchers.IO) {
        uris.mapNotNull { uri -> readSingleTrack(uri) }
    }

    /**
     * Extracts embedded cover artwork for already-imported local tracks that currently lack a cached artworkUri.
     */
    suspend fun backfillMissingArtwork(tracks: List<TrackEntity>): List<TrackEntity> = withContext(Dispatchers.IO) {
        tracks.mapNotNull { track ->
            if (track.source != TrackSource.LOCAL || !track.artworkUrl.isNullOrBlank()) return@mapNotNull null
            val rawUri = track.localUri ?: return@mapNotNull null
            val uri = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return@mapNotNull null
            val artUri = extractEmbeddedArtworkUri(uri = uri, stableId = track.id) ?: return@mapNotNull null
            track.copy(artworkUrl = artUri)
        }
    }

    private fun readSingleTrack(uri: Uri): TrackEntity? {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }

        val displayName = queryDisplayName(uri)
        val fallbackTitle = displayName
            ?.substringBeforeLast('.')
            ?.ifBlank { null }
            ?: uri.lastPathSegment
            ?: "Local Track"

        var title = fallbackTitle
        var artist = "Local Audio"
        var album: String? = null
        var durationMs = 0L
        var embeddedArtBytes: ByteArray? = null

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?.let { title = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
                ?.let { artist = it }
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.takeIf { it.isNotBlank() }
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            embeddedArtBytes = retriever.embeddedPicture
        } catch (_: Throwable) {
            // Fall back to OpenableColumns display name if metadata retrieval fails.
        } finally {
            runCatching { retriever.release() }
        }

        val stableId = "local:${sha1Hex(uri.toString()).take(16)}"
        val artworkUrl = embeddedArtBytes?.let { bytes ->
            cacheArtworkBytes(stableId = stableId, bytes = bytes)
        }
        return TrackEntity(
            id = stableId,
            source = TrackSource.LOCAL,
            localUri = uri.toString(),
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
        )
    }

    private fun extractEmbeddedArtworkUri(uri: Uri, stableId: String): String? {
        val existingFile = artworkFileFor(stableId)
        if (existingFile.exists() && existingFile.length() > 0L) {
            return Uri.fromFile(existingFile).toString()
        }
        val retriever = MediaMetadataRetriever()
        val bytes = try {
            retriever.setDataSource(context, uri)
            retriever.embeddedPicture
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
        return bytes?.let { cacheArtworkBytes(stableId = stableId, bytes = it) }
    }

    private fun cacheArtworkBytes(stableId: String, bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        return runCatching {
            val file = artworkFileFor(stableId)
            if (!file.exists() || file.length() == 0L) {
                file.writeBytes(bytes)
            }
            Uri.fromFile(file).toString()
        }.getOrNull()
    }

    private fun artworkFileFor(stableId: String): File {
        val safeName = stableId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(artworkDir, "$safeName.jpg")
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()

    private fun sha1Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
