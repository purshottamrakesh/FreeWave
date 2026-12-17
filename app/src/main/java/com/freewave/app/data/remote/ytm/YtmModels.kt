package com.freewave.app.data.remote.ytm

import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.playback.PlaybackTrack
import com.freewave.app.playback.toPlaybackTrack

enum class YtmItemKind {
    SONG,
    VIDEO,
    ALBUM,
    ARTIST,
    PLAYLIST,
}

data class YtmTrackItem(
    val videoId: String,
    val title: String,
    val artist: String,
    val artistBrowseId: String? = null,
    val album: String? = null,
    val albumBrowseId: String? = null,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val isExplicit: Boolean = false,
    val playlistId: String? = null,
    val params: String? = null,
    val kind: YtmItemKind = YtmItemKind.SONG,
    val spotifyId: String? = null,
) {
    val cacheKey: String
        get() = spotifyId?.let { "spotify:$it" } ?: "ytm:$videoId"

    fun toTrackEntity(): TrackEntity = if (spotifyId != null) {
        TrackEntity(
            id = "spotify:$spotifyId",
            source = TrackSource.SPOTIFY,
            ytmVideoId = videoId.takeIf { it.isNotBlank() && !it.startsWith("spotify:") && it != spotifyId },
            spotifyId = spotifyId,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
        )
    } else {
        TrackEntity(
            id = "ytm:$videoId",
            source = TrackSource.YTM,
            ytmVideoId = videoId,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
        )
    }

    fun toPlaybackTrack(): PlaybackTrack = toTrackEntity().toPlaybackTrack()
}

sealed interface YtmShelfEntry {
    data class Track(val item: YtmTrackItem) : YtmShelfEntry

    data class Card(
        val title: String,
        val subtitle: String,
        val browseId: String,
        val params: String? = null,
        val artworkUrl: String? = null,
        val kind: YtmItemKind,
        val playlistId: String? = null,
    ) : YtmShelfEntry
}

data class YtmHomeSection(
    val title: String,
    val strapline: String? = null,
    val entries: List<YtmShelfEntry>,
)

data class YtmMoodChip(
    val title: String,
    val browseId: String,
    val params: String? = null,
    val accentColor: Long? = null,
)

data class YtmHomeFeed(
    val sections: List<YtmHomeSection> = emptyList(),
    val moods: List<YtmMoodChip> = emptyList(),
    val continuation: String? = null,
)

enum class YtmSearchFilter(
    val label: String,
    val params: String?,
) {
    ALL("All", null),
    SONGS("Songs", "EgWKAQIIAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    VIDEOS("Videos", "EgWKAQIQAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    ALBUMS("Albums", "EgWKAQIYAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    ARTISTS("Artists", "EgWKAQIgAWoSEAQQAxAFEAkQChAVEA4QEBAR"),
    PLAYLISTS("Playlists", "EgeKAQQoAEABahIQBBADEAUQCRAKEBUQDhAQEBE%3D"),
}

data class YtmSearchResults(
    val tracks: List<YtmTrackItem> = emptyList(),
    val albums: List<YtmShelfEntry.Card> = emptyList(),
    val artists: List<YtmShelfEntry.Card> = emptyList(),
    val playlists: List<YtmShelfEntry.Card> = emptyList(),
    val continuation: String? = null,
)

data class YtmRadioQueue(
    val tracks: List<YtmTrackItem> = emptyList(),
    val playlistId: String? = null,
    val continuation: String? = null,
)

data class YtmBrowseDetail(
    val browseId: String,
    val kind: YtmItemKind,
    val title: String,
    val subtitle: String = "",
    val description: String? = null,
    val artworkUrl: String? = null,
    val tracks: List<YtmTrackItem> = emptyList(),
    val sections: List<YtmHomeSection> = emptyList(),
    val radioPlaylistId: String? = null,
    val continuation: String? = null,
)
