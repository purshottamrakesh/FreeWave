package com.freewave.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.freewave.app.data.local.entity.SpotifyAlbumEntity
import com.freewave.app.data.local.entity.SpotifyArtistEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SpotifyCatalogDao {
    @Upsert
    suspend fun upsertArtists(artists: List<SpotifyArtistEntity>)

    @Query("SELECT * FROM spotify_artists ORDER BY name ASC")
    fun observeFollowedArtists(): Flow<List<SpotifyArtistEntity>>

    @Query("SELECT * FROM spotify_artists ORDER BY name ASC")
    suspend fun getFollowedArtists(): List<SpotifyArtistEntity>

    @Query("DELETE FROM spotify_artists")
    suspend fun clearFollowedArtists()

    @Transaction
    suspend fun replaceFollowedArtists(artists: List<SpotifyArtistEntity>) {
        clearFollowedArtists()
        if (artists.isNotEmpty()) {
            upsertArtists(artists)
        }
    }

    @Upsert
    suspend fun upsertAlbums(albums: List<SpotifyAlbumEntity>)

    @Query("SELECT * FROM spotify_albums ORDER BY syncedAt DESC, name ASC")
    fun observeSavedAlbums(): Flow<List<SpotifyAlbumEntity>>

    @Query("SELECT * FROM spotify_albums ORDER BY syncedAt DESC, name ASC")
    suspend fun getSavedAlbums(): List<SpotifyAlbumEntity>

    @Query("DELETE FROM spotify_albums")
    suspend fun clearSavedAlbums()

    @Transaction
    suspend fun replaceSavedAlbums(albums: List<SpotifyAlbumEntity>) {
        clearSavedAlbums()
        if (albums.isNotEmpty()) {
            upsertAlbums(albums)
        }
    }
}
