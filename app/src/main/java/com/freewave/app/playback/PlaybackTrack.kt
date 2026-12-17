package com.freewave.app.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource

data class PlaybackTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val uri: String,
    val artworkUri: String? = null,
    val durationMs: Long = 0L,
    val ytmVideoId: String? = null,
    val isLocal: Boolean = false,
) {
    val cacheKey: String
        get() = ytmVideoId?.let { "ytm:$it" } ?: id
}

fun TrackEntity.toPlaybackTrack(): PlaybackTrack {
    val resolvedUri = when (source) {
        TrackSource.LOCAL -> localUri ?: ""
        TrackSource.YTM -> "ytm://${ytmVideoId ?: id.removePrefix("ytm:")}"
        TrackSource.SPOTIFY -> {
            if (!ytmVideoId.isNullOrBlank()) {
                "ytm://$ytmVideoId"
            } else {
                "spotify://${spotifyId ?: id.removePrefix("spotify:")}"
            }
        }
    }
    return PlaybackTrack(
        id = id,
        title = title,
        artist = artist,
        album = album,
        uri = resolvedUri,
        artworkUri = artworkUrl,
        durationMs = durationMs,
        ytmVideoId = ytmVideoId,
        isLocal = source == TrackSource.LOCAL,
    )
}

@OptIn(UnstableApi::class)
fun PlaybackTrack.toMediaItem(): MediaItem {
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .setArtworkUri(artworkUri?.let(Uri::parse))
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .build()

    val builder = MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        .setMediaMetadata(metadata)

    if (!isLocal) {
        builder.setCustomCacheKey(cacheKey)
    }
    return builder.build()
}

fun MediaItem.toPlaybackTrack(): PlaybackTrack {
    val meta = mediaMetadata
    val uriStr = localConfiguration?.uri?.toString().orEmpty()
    val isLocalScheme = uriStr.startsWith("content:") ||
        uriStr.startsWith("file:") ||
        uriStr.startsWith("android.resource:")
    val ytmId = if (uriStr.startsWith("ytm://")) uriStr.removePrefix("ytm://") else null
    return PlaybackTrack(
        id = mediaId,
        title = meta.title?.toString().orEmpty().ifBlank { "Unknown Title" },
        artist = meta.artist?.toString().orEmpty().ifBlank { "Unknown Artist" },
        album = meta.albumTitle?.toString(),
        uri = uriStr,
        artworkUri = meta.artworkUri?.toString(),
        durationMs = 0L,
        ytmVideoId = ytmId,
        isLocal = isLocalScheme,
    )
}
