package com.freewave.app.data.remote.spotify

import com.freewave.app.data.remote.ytm.YtmBrowseDetail
import com.freewave.app.data.remote.ytm.YtmHomeFeed
import com.freewave.app.data.remote.ytm.YtmHomeSection
import com.freewave.app.data.remote.ytm.YtmItemKind
import com.freewave.app.data.remote.ytm.YtmSearchFilter
import com.freewave.app.data.remote.ytm.YtmSearchResults
import com.freewave.app.data.remote.ytm.YtmShelfEntry
import com.freewave.app.data.remote.ytm.YtmTrackItem

const val SPOTIFY_ARTIST_BROWSE_PREFIX = "spotify:artist:"
const val SPOTIFY_ALBUM_BROWSE_PREFIX = "spotify:album:"
const val SPOTIFY_PLAYLIST_BROWSE_PREFIX = "spotify:playlist:"

fun SpotifyTrackItem.toYtmTrackItem(cachedYtmVideoId: String? = null): YtmTrackItem {
    val spId = spotifyId ?: "${title.lowercase()}_${artists.lowercase()}"
    return YtmTrackItem(
        videoId = cachedYtmVideoId ?: spId,
        title = title,
        artist = artists,
        artistBrowseId = artistId?.let { "$SPOTIFY_ARTIST_BROWSE_PREFIX$it" },
        album = album,
        albumBrowseId = albumId?.let { "$SPOTIFY_ALBUM_BROWSE_PREFIX$it" },
        durationMs = durationMs,
        artworkUrl = artworkUrl,
        kind = YtmItemKind.SONG,
        spotifyId = spId,
    )
}

fun SpotifyPlaylistSummary.toShelfCard(): YtmShelfEntry.Card = YtmShelfEntry.Card(
    title = name,
    subtitle = listOfNotNull(ownerName, if (trackCount > 0) "$trackCount tracks" else null)
        .joinToString(" • ")
        .ifBlank { "Spotify Playlist" },
    browseId = "$SPOTIFY_PLAYLIST_BROWSE_PREFIX$spotifyPlaylistId",
    artworkUrl = artworkUrl,
    kind = YtmItemKind.PLAYLIST,
)

fun SpotifyArtistItem.toShelfCard(): YtmShelfEntry.Card = YtmShelfEntry.Card(
    title = name,
    subtitle = genres.take(2).joinToString(", ").ifBlank { "Artist on Spotify" },
    browseId = "$SPOTIFY_ARTIST_BROWSE_PREFIX$spotifyArtistId",
    artworkUrl = artworkUrl,
    kind = YtmItemKind.ARTIST,
)

fun SpotifyAlbumItem.toShelfCard(): YtmShelfEntry.Card = YtmShelfEntry.Card(
    title = name,
    subtitle = listOfNotNull(artists, releaseYear).joinToString(" • ").ifBlank { "Album" },
    browseId = "$SPOTIFY_ALBUM_BROWSE_PREFIX$spotifyAlbumId",
    artworkUrl = artworkUrl,
    kind = YtmItemKind.ALBUM,
)

fun SpotifyHomeFeed.toYtmHomeFeed(): YtmHomeFeed {
    val mappedSections = sections.mapNotNull { sec ->
        val entries = buildList {
            sec.tracks.forEach { add(YtmShelfEntry.Track(it.toYtmTrackItem())) }
            sec.playlists.forEach { add(it.toShelfCard()) }
            sec.albums.forEach { add(it.toShelfCard()) }
            sec.artists.forEach { add(it.toShelfCard()) }
        }
        if (entries.isEmpty()) null else YtmHomeSection(
            title = sec.title,
            strapline = sec.subtitle,
            entries = entries,
        )
    }
    return YtmHomeFeed(sections = mappedSections)
}

fun SpotifySearchResults.toYtmSearchResults(filter: YtmSearchFilter): YtmSearchResults =
    when (filter) {
        YtmSearchFilter.SONGS -> YtmSearchResults(tracks = tracks.map { it.toYtmTrackItem() })
        YtmSearchFilter.VIDEOS -> YtmSearchResults(tracks = tracks.map { it.toYtmTrackItem() })
        YtmSearchFilter.ALBUMS -> YtmSearchResults(albums = albums.map { it.toShelfCard() })
        YtmSearchFilter.ARTISTS -> YtmSearchResults(artists = artists.map { it.toShelfCard() })
        YtmSearchFilter.PLAYLISTS -> YtmSearchResults(playlists = playlists.map { it.toShelfCard() })
        YtmSearchFilter.ALL -> YtmSearchResults(
            tracks = tracks.map { it.toYtmTrackItem() },
            albums = albums.map { it.toShelfCard() },
            artists = artists.map { it.toShelfCard() },
            playlists = playlists.map { it.toShelfCard() },
        )
    }

fun SpotifyArtistDetail.toYtmBrowseDetail(): YtmBrowseDetail = YtmBrowseDetail(
    browseId = "$SPOTIFY_ARTIST_BROWSE_PREFIX${artist.spotifyArtistId}",
    title = artist.name,
    subtitle = artist.genres.take(3).joinToString(" • ").ifBlank { "Spotify Artist" },
    artworkUrl = artist.artworkUrl,
    kind = YtmItemKind.ARTIST,
    tracks = topTracks.map { it.toYtmTrackItem() },
    sections = if (albums.isNotEmpty()) {
        listOf(
            YtmHomeSection(
                title = "Albums & Singles",
                entries = albums.map { it.toShelfCard() },
            ),
        )
    } else {
        emptyList()
    },
)

fun SpotifyAlbumDetail.toYtmBrowseDetail(): YtmBrowseDetail = YtmBrowseDetail(
    browseId = "$SPOTIFY_ALBUM_BROWSE_PREFIX${album.spotifyAlbumId}",
    title = album.name,
    subtitle = listOfNotNull(album.artists, album.releaseYear).joinToString(" • "),
    artworkUrl = album.artworkUrl,
    kind = YtmItemKind.ALBUM,
    tracks = tracks.map { it.toYtmTrackItem() },
)

fun SpotifyCollection.toYtmBrowseDetail(): YtmBrowseDetail = YtmBrowseDetail(
    browseId = "$SPOTIFY_PLAYLIST_BROWSE_PREFIX$externalId",
    title = name,
    subtitle = "Spotify • ${tracks.size} tracks",
    artworkUrl = artworkUrl,
    kind = YtmItemKind.PLAYLIST,
    tracks = tracks.map { it.toYtmTrackItem() },
)
