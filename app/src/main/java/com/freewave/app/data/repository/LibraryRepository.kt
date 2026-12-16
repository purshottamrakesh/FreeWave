package com.freewave.app.data.repository

import com.freewave.app.data.local.dao.HistoryDao
import com.freewave.app.data.local.dao.PlaylistDao
import com.freewave.app.data.local.dao.TrackDao
import com.freewave.app.data.local.entity.PlayHistoryEntity
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistTrackCrossRef
import com.freewave.app.data.local.entity.SearchHistoryEntity
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LibraryRepository @Inject constructor(
    private val trackDao: TrackDao,
    private val playlistDao: PlaylistDao,
    private val historyDao: HistoryDao,
) {
    fun observeLikedTracks(): Flow<List<TrackEntity>> = trackDao.observeLiked()

    fun observeTracksBySource(source: TrackSource): Flow<List<TrackEntity>> =
        trackDao.observeBySource(source)

    fun observeTrack(trackId: String): Flow<TrackEntity?> = trackDao.observeById(trackId)

    suspend fun upsertTrack(track: TrackEntity) = trackDao.upsert(track)

    suspend fun upsertTracks(tracks: List<TrackEntity>) = trackDao.upsertAll(tracks)

    suspend fun getTrackById(trackId: String): TrackEntity? = trackDao.getById(trackId)

    suspend fun updateTrackLocalUri(trackId: String, localUri: String?) =
        trackDao.updateLocalUri(trackId, localUri)

    suspend fun setTrackLiked(trackId: String, liked: Boolean) =
        trackDao.setLiked(trackId, liked)

    suspend fun toggleLike(trackId: String): Boolean {
        val current = trackDao.getById(trackId) ?: return false
        val nextLiked = !current.isLiked
        trackDao.setLiked(trackId, nextLiked)
        return nextLiked
    }

    suspend fun searchLocalTracks(query: String, limit: Int = 50): List<TrackEntity> =
        trackDao.searchLocal(query, limit)

    fun observePlaylists(): Flow<List<PlaylistEntity>> = playlistDao.observeAll()

    fun observePlaylistTracks(playlistId: String): Flow<List<TrackEntity>> =
        playlistDao.observeTracksInPlaylist(playlistId)

    suspend fun getPlaylistTracks(playlistId: String): List<TrackEntity> =
        playlistDao.getTracksInPlaylist(playlistId)

    suspend fun upsertPlaylist(playlist: PlaylistEntity) = playlistDao.upsert(playlist)

    suspend fun deletePlaylist(playlistId: String) = playlistDao.deleteById(playlistId)

    suspend fun addTrackToPlaylist(playlistId: String, track: TrackEntity) {
        trackDao.upsert(track)
        val nextPos = playlistDao.getMaxPosition(playlistId) + 1
        playlistDao.upsertCrossRefs(
            listOf(
                PlaylistTrackCrossRef(
                    playlistId = playlistId,
                    trackId = track.id,
                    position = nextPos,
                ),
            ),
        )
    }

    suspend fun replacePlaylistTracks(playlistId: String, tracks: List<TrackEntity>) {
        if (tracks.isNotEmpty()) {
            trackDao.upsertAll(tracks)
        }
        playlistDao.replacePlaylistTracks(playlistId, tracks.map { it.id })
    }

    suspend fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        playlistDao.removeTrackFromPlaylist(playlistId, trackId)
        val remaining = playlistDao.getTracksInPlaylist(playlistId)
        playlistDao.replacePlaylistTracks(playlistId, remaining.map { it.id })
    }

    suspend fun reorderPlaylistTrack(playlistId: String, fromIndex: Int, toIndex: Int) {
        val current = playlistDao.getTracksInPlaylist(playlistId).toMutableList()
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) {
            return
        }
        val moved = current.removeAt(fromIndex)
        current.add(toIndex, moved)
        playlistDao.replacePlaylistTracks(playlistId, current.map { it.id })
    }

    fun observeRecentSearches(limit: Int = 20): Flow<List<SearchHistoryEntity>> =
        historyDao.observeRecentSearches(limit)

    suspend fun recordSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            historyDao.upsertSearch(SearchHistoryEntity(query = trimmed))
        }
    }

    suspend fun clearSearchHistory() = historyDao.clearSearchHistory()

    fun observeRecentlyPlayed(limit: Int = 50): Flow<List<TrackEntity>> =
        historyDao.observeRecentlyPlayed(limit)

    suspend fun recordPlay(track: TrackEntity, durationPlayedMs: Long = 0L) {
        trackDao.upsert(track)
        historyDao.insertPlayHistory(
            PlayHistoryEntity(
                trackId = track.id,
                durationPlayedMs = durationPlayedMs,
            ),
        )
    }
}
