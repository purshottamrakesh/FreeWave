package com.freewave.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "spotify_artists",
    indices = [Index(value = ["spotifyArtistId"])],
)
data class SpotifyArtistEntity(
    @PrimaryKey val id: String,
    val spotifyArtistId: String,
    val name: String,
    val artworkUrl: String? = null,
    val genresJson: String = "[]",
    val followers: Int = 0,
    val syncedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "spotify_albums",
    indices = [Index(value = ["spotifyAlbumId"])],
)
data class SpotifyAlbumEntity(
    @PrimaryKey val id: String,
    val spotifyAlbumId: String,
    val name: String,
    val artists: String,
    val artworkUrl: String? = null,
    val releaseYear: String? = null,
    val trackCount: Int = 0,
    val syncedAt: Long = System.currentTimeMillis(),
)
