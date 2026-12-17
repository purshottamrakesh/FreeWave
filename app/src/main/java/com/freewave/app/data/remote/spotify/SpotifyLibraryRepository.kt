package com.freewave.app.data.remote.spotify

import com.freewave.app.data.local.dao.SpotifyCatalogDao
import com.freewave.app.data.local.dao.TrackDao
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistSource
import com.freewave.app.data.local.entity.SpotifyAlbumEntity
import com.freewave.app.data.local.entity.SpotifyArtistEntity
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.preferences.TokenCredentialStore
import com.freewave.app.data.repository.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class SpotifyLibrarySyncSummary(
    val likedTrackCount: Int,
    val syncedPlaylistCount: Int,
    val followedArtistCount: Int,
    val savedAlbumCount: Int,
)

/**
 * Coordinates direct authenticated Spotify catalog loading and non-destructive Room persistence:
 * - Liked Songs (`spotify_liked_songs` playlist + `isLiked = true` tracks)
 * - Personal & Saved Playlists (`PlaylistSource.SPOTIFY`)
 * - Followed Artists (`spotify_artists`)
 * - Saved Albums (`spotify_albums`)
 *
 * Always preserves previously resolved `ytmVideoId` / `localUri` mappings on existing tracks.
 */
@Singleton
class SpotifyLibraryRepository @Inject constructor(
    private val webApiClient: SpotifyWebApiClient,
    private val libraryRepository: LibraryRepository,
    private val spotifyCatalogDao: SpotifyCatalogDao,
    private val trackDao: TrackDao,
    private val tokenStore: TokenCredentialStore,
) {
    private val json = Json { encodeDefaults = true }

    fun observeFollowedArtists(): Flow<List<SpotifyArtistEntity>> =
        spotifyCatalogDao.observeFollowedArtists()

    fun observeSavedAlbums(): Flow<List<SpotifyAlbumEntity>> =
        spotifyCatalogDao.observeSavedAlbums()

    fun observeLikedSpotifyTracks(): Flow<List<TrackEntity>> =
        trackDao.observeLikedBySource(TrackSource.SPOTIFY)

    suspend fun syncFullSpotifyLibrary(): Result<SpotifyLibrarySyncSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (likedResult, playlistsResult, artistsResult, albumsResult) = coroutineScope {
                    val likedDef = async { webApiClient.fetchLikedSongs() }
                    val playlistsDef = async { webApiClient.fetchUserPlaylists() }
                    val artistsDef = async { webApiClient.fetchFollowedArtists() }
                    val albumsDef = async { webApiClient.fetchSavedAlbums() }
                    Quadruple(
                        likedDef.await(),
                        playlistsDef.await(),
                        artistsDef.await(),
                        albumsDef.await(),
                    )
                }

                val likedItems = likedResult.getOrThrow()
                val playlistSummaries = playlistsResult.getOrThrow()
                val artistItems = artistsResult.getOrElse { emptyList() }
                val albumItems = albumsResult.getOrElse { emptyList() }

                val likedEntities = mapPreservingExisting(likedItems, forceLiked = true)
                if (likedEntities.isNotEmpty()) {
                    libraryRepository.upsertPlaylist(
                        PlaylistEntity(
                            id = LIKED_SONGS_PLAYLIST_ID,
                            name = "Liked Songs",
                            source = PlaylistSource.SPOTIFY,
                            externalId = "liked",
                            artworkUrl = likedEntities.firstOrNull()?.artworkUrl,
                        ),
                    )
                    libraryRepository.replacePlaylistTracks(LIKED_SONGS_PLAYLIST_ID, likedEntities)
                }

                val semaphore = Semaphore(4)
                val syncedPlaylistsCount = coroutineScope {
                    playlistSummaries.map { summary ->
                        async {
                            semaphore.withPermit {
                                val collection = webApiClient
                                    .fetchPlaylistCollection(summary.spotifyPlaylistId)
                                    .getOrNull() ?: return@withPermit false
                                val trackEntities = mapPreservingExisting(collection.tracks, forceLiked = null)
                                libraryRepository.upsertPlaylist(
                                    PlaylistEntity(
                                        id = "spotify_pl_${summary.spotifyPlaylistId}",
                                        name = summary.name,
                                        source = PlaylistSource.SPOTIFY,
                                        externalId = summary.spotifyPlaylistId,
                                        artworkUrl = summary.artworkUrl ?: trackEntities.firstOrNull()?.artworkUrl,
                                    ),
                                )
                                libraryRepository.replacePlaylistTracks(
                                    "spotify_pl_${summary.spotifyPlaylistId}",
                                    trackEntities,
                                )
                                true
                            }
                        }
                    }.awaitAll().count { it }
                }

                spotifyCatalogDao.replaceFollowedArtists(
                    artistItems.map { artist ->
                        SpotifyArtistEntity(
                            id = "spotify_artist_${artist.spotifyArtistId}",
                            spotifyArtistId = artist.spotifyArtistId,
                            name = artist.name,
                            artworkUrl = artist.artworkUrl,
                            genresJson = json.encodeToString(artist.genres),
                            followers = artist.followers,
                        )
                    },
                )

                spotifyCatalogDao.replaceSavedAlbums(
                    albumItems.map { album ->
                        SpotifyAlbumEntity(
                            id = "spotify_album_${album.spotifyAlbumId}",
                            spotifyAlbumId = album.spotifyAlbumId,
                            name = album.name,
                            artists = album.artists,
                            artworkUrl = album.artworkUrl,
                            releaseYear = album.releaseYear,
                            trackCount = album.trackCount,
                        )
                    },
                )

                tokenStore.markSpotifySynced()

                SpotifyLibrarySyncSummary(
                    likedTrackCount = likedEntities.size,
                    syncedPlaylistCount = syncedPlaylistsCount,
                    followedArtistCount = artistItems.size,
                    savedAlbumCount = albumItems.size,
                )
            }
        }

    private suspend fun mapPreservingExisting(
        items: List<SpotifyTrackItem>,
        forceLiked: Boolean?,
    ): List<TrackEntity> {
        val result = ArrayList<TrackEntity>(items.size)
        for (item in items) {
            val spId = item.spotifyId ?: "${item.title.lowercase()}_${item.artists.lowercase()}"
            val entityId = "spotify:$spId"
            val existing = trackDao.getById(entityId) ?: item.spotifyId?.let { trackDao.getBySpotifyId(it) }
            result += item.toSpotifyTrackEntity(
                existing = existing,
                isLiked = forceLiked ?: existing?.isLiked ?: false,
            )
        }
        return result
    }

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )

    companion object {
        const val LIKED_SONGS_PLAYLIST_ID = "spotify_liked_songs"
    }
}

fun SpotifyTrackItem.toSpotifyTrackEntity(
    existing: TrackEntity? = null,
    isLiked: Boolean = existing?.isLiked ?: false,
): TrackEntity {
    val cleanId = spotifyId ?: "${title.lowercase()}_${artists.lowercase()}"
    return TrackEntity(
        id = existing?.id ?: "spotify:$cleanId",
        source = TrackSource.SPOTIFY,
        ytmVideoId = existing?.ytmVideoId,
        localUri = existing?.localUri,
        spotifyId = spotifyId ?: existing?.spotifyId,
        previewUrl = previewUrl ?: existing?.previewUrl,
        title = title,
        artist = artists,
        album = album ?: existing?.album,
        durationMs = if (durationMs > 0L) durationMs else (existing?.durationMs ?: 0L),
        artworkUrl = artworkUrl ?: existing?.artworkUrl,
        loudnessDb = existing?.loudnessDb,
        isLiked = isLiked,
        addedAt = existing?.addedAt ?: System.currentTimeMillis(),
    )
}
