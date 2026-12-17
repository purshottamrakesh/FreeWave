package com.freewave.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    @Upsert
    suspend fun upsert(track: TrackEntity)

    @Upsert
    suspend fun upsertAll(tracks: List<TrackEntity>)

    @Query("SELECT * FROM tracks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE spotifyId = :spotifyId LIMIT 1")
    suspend fun getBySpotifyId(spotifyId: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<TrackEntity?>

    @Query("SELECT * FROM tracks WHERE isLiked = 1 ORDER BY addedAt DESC")
    fun observeLiked(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE source = :source AND isLiked = 1 ORDER BY addedAt DESC")
    fun observeLikedBySource(source: TrackSource): Flow<List<TrackEntity>>

    @Query("UPDATE tracks SET ytmVideoId = :ytmVideoId WHERE id = :id")
    suspend fun updateYtmVideoId(id: String, ytmVideoId: String)

    @Query("SELECT * FROM tracks WHERE source = :source ORDER BY addedAt DESC")
    fun observeBySource(source: TrackSource): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks
        WHERE title LIKE '%' || :query || '%'
           OR artist LIKE '%' || :query || '%'
           OR COALESCE(album, '') LIKE '%' || :query || '%'
        ORDER BY title ASC
        LIMIT :limit
        """
    )
    suspend fun searchLocal(query: String, limit: Int = 50): List<TrackEntity>

    @Query("UPDATE tracks SET isLiked = :isLiked WHERE id = :id")
    suspend fun setLiked(id: String, isLiked: Boolean)

    @Query("UPDATE tracks SET localUri = :localUri WHERE id = :id")
    suspend fun updateLocalUri(id: String, localUri: String?)

    @Query("DELETE FROM tracks WHERE id = :id")
    suspend fun deleteById(id: String)
}
