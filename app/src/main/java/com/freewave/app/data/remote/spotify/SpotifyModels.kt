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
    val previewUrl: String? = null,
    val albumId: String? = null,
    val artistId: String? = null,
)

data class SpotifyArtistItem(
    val spotifyArtistId: String,
    val name: String,
    val artworkUrl: String? = null,
    val genres: List<String> = emptyList(),
    val followers: Int = 0,
)

data class SpotifyAlbumItem(
    val spotifyAlbumId: String,
    val name: String,
    val artists: String,
    val artworkUrl: String? = null,
    val releaseYear: String? = null,
    val trackCount: Int = 0,
)

data class SpotifyPlaylistSummary(
    val spotifyPlaylistId: String,
    val name: String,
    val ownerName: String? = null,
    val artworkUrl: String? = null,
    val trackCount: Int = 0,
    val isLikedSongs: Boolean = false,
)

data class SpotifySearchResults(
    val tracks: List<SpotifyTrackItem> = emptyList(),
    val albums: List<SpotifyAlbumItem> = emptyList(),
    val artists: List<SpotifyArtistItem> = emptyList(),
    val playlists: List<SpotifyPlaylistSummary> = emptyList(),
)

data class SpotifyHomeSection(
    val title: String,
    val subtitle: String? = null,
    val tracks: List<SpotifyTrackItem> = emptyList(),
    val playlists: List<SpotifyPlaylistSummary> = emptyList(),
    val albums: List<SpotifyAlbumItem> = emptyList(),
    val artists: List<SpotifyArtistItem> = emptyList(),
)

data class SpotifyHomeFeed(
    val sections: List<SpotifyHomeSection> = emptyList(),
)

data class SpotifyAlbumDetail(
    val album: SpotifyAlbumItem,
    val tracks: List<SpotifyTrackItem>,
)

data class SpotifyArtistDetail(
    val artist: SpotifyArtistItem,
    val topTracks: List<SpotifyTrackItem>,
    val albums: List<SpotifyAlbumItem>,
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
