package com.freewave.app.data.remote.spotify

import com.freewave.app.data.remote.ytm.YtmTrackItem

enum class SpotifyResourceKind(val embedPath: String) {
    PLAYLIST("playlist"),
    ALBUM("album"),
    TRACK("track"),
    LIKED_SONGS("playlist"),
}

data class SpotifyParsedUrl(
    val kind: SpotifyResourceKind,
    val id: String,
)

data class SpotifyTrackItem(
    val spotifyId: String?,
    val title: String,
    val artists: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
)

data class SpotifyCollection(
    val kind: SpotifyResourceKind,
    val externalId: String,
    val name: String,
    val artworkUrl: String? = null,
    val tracks: List<SpotifyTrackItem>,
)

enum class MatchStatus {
    EXACT,
    PROBABLE,
    UNMATCHED,
}

data class SpotifyMatchEntry(
    val sourceTrack: SpotifyTrackItem,
    val matchedTrack: YtmTrackItem?,
    val alternates: List<YtmTrackItem> = emptyList(),
    val score: Int = 0,
    val status: MatchStatus = if (matchedTrack == null) MatchStatus.UNMATCHED else MatchStatus.PROBABLE,
)
