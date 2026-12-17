package com.freewave.app.playback

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.remote.spotify.SpotifyTrackItem

data class PlaybackTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val uri: String,
    val artworkUri: String? = null,
    val durationMs: Long = 0L,
    val ytmVideoId: String? = null,
    val spotifyId: String? = null,
    val isLocal: Boolean = false,
) {
    val cacheKey: String
        get() = when {
            id.startsWith("spotify:") -> id
            ytmVideoId != null -> "ytm:$ytmVideoId"
            else -> id
        }
}

fun TrackEntity.toPlaybackTrack(): PlaybackTrack {
    val resolvedUri = when (source) {
        TrackSource.LOCAL -> localUri ?: ""
        TrackSource.YTM -> "ytm://${ytmVideoId ?: id.removePrefix("ytm:")}"
        TrackSource.SPOTIFY -> {
            if (!ytmVideoId.isNullOrBlank()) {
                "ytm://$ytmVideoId"
            } else {
                buildSpotifyPlaybackUri(
                    spotifyId = spotifyId ?: id.removePrefix("spotify:"),
                    title = title,
                    artist = artist,
                    durationMs = durationMs,
                )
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
        spotifyId = spotifyId,
        isLocal = source == TrackSource.LOCAL,
    )
}

fun SpotifyTrackItem.toPlaybackTrack(cachedYtmVideoId: String? = null): PlaybackTrack {
    val spId = spotifyId ?: "${title.lowercase()}_${artists.lowercase()}"
    val resolvedUri = if (!cachedYtmVideoId.isNullOrBlank()) {
        "ytm://$cachedYtmVideoId"
    } else {
        buildSpotifyPlaybackUri(
            spotifyId = spId,
            title = title,
            artist = artists,
            durationMs = durationMs,
        )
    }
    return PlaybackTrack(
        id = "spotify:$spId",
        title = title,
        artist = artists,
        album = album,
        uri = resolvedUri,
        artworkUri = artworkUrl,
        durationMs = durationMs,
        ytmVideoId = cachedYtmVideoId,
        spotifyId = spotifyId,
        isLocal = false,
    )
}

private fun buildSpotifyPlaybackUri(
    spotifyId: String,
    title: String,
    artist: String,
    durationMs: Long,
): String {
    return Uri.Builder()
        .scheme("spotify")
        .authority(spotifyId)
        .appendQueryParameter("title", title)
        .appendQueryParameter("artist", artist)
        .appendQueryParameter("durationMs", durationMs.toString())
        .build()
        .toString()
}

@OptIn(UnstableApi::class)
fun PlaybackTrack.toMediaItem(): MediaItem {
    val extras = Bundle().apply {
        putLong(EXTRA_DURATION_MS, durationMs)
        spotifyId?.let { putString(EXTRA_SPOTIFY_ID, it) }
    }
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .setArtworkUri(artworkUri?.let(Uri::parse))
        .setExtras(extras)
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
    val ytmId = if (uriStr.startsWith("ytm://")) {
        uriStr.removePrefix("ytm://").substringBefore('?').takeIf { it.isNotBlank() }
    } else {
        null
    }
    val parsedUri = if (uriStr.startsWith("spotify://")) runCatching { Uri.parse(uriStr) }.getOrNull() else null
    val resolvedSpotifyId = meta.extras?.getString(EXTRA_SPOTIFY_ID)
        ?: parsedUri?.host?.takeIf { it.isNotBlank() }
        ?: if (mediaId.startsWith("spotify:")) mediaId.removePrefix("spotify:") else null
    val resolvedDurationMs = meta.extras?.getLong(EXTRA_DURATION_MS, 0L)?.takeIf { it > 0L }
        ?: parsedUri?.getQueryParameter("durationMs")?.toLongOrNull()
        ?: 0L
    return PlaybackTrack(
        id = mediaId,
        title = meta.title?.toString().orEmpty().ifBlank { "Unknown Title" },
        artist = meta.artist?.toString().orEmpty().ifBlank { "Unknown Artist" },
        album = meta.albumTitle?.toString(),
        uri = uriStr,
        artworkUri = meta.artworkUri?.toString(),
        durationMs = resolvedDurationMs,
        ytmVideoId = ytmId,
        spotifyId = resolvedSpotifyId,
        isLocal = isLocalScheme,
    )
}

private const val EXTRA_DURATION_MS = "com.freewave.extra.DURATION_MS"
private const val EXTRA_SPOTIFY_ID = "com.freewave.extra.SPOTIFY_ID"
