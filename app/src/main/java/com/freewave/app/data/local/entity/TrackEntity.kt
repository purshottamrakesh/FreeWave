package com.freewave.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["ytmVideoId"]),
        Index(value = ["spotifyId"]),
        Index(value = ["source"]),
        Index(value = ["isLiked"]),
    ],
)
data class TrackEntity(
    @PrimaryKey val id: String,
    val source: TrackSource,
    val ytmVideoId: String? = null,
    val localUri: String? = null,
    val spotifyId: String? = null,
    val previewUrl: String? = null,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long,
    val artworkUrl: String? = null,
    val loudnessDb: Float? = null,
    val isLiked: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
)
