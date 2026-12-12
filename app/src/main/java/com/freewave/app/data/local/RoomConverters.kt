package com.freewave.app.data.local

import androidx.room.TypeConverter
import com.freewave.app.data.local.entity.PlaylistSource
import com.freewave.app.data.local.entity.SpatialProfile
import com.freewave.app.data.local.entity.TrackSource

class RoomConverters {
    @TypeConverter
    fun fromTrackSource(value: TrackSource): String = value.name

    @TypeConverter
    fun toTrackSource(value: String): TrackSource = TrackSource.valueOf(value)

    @TypeConverter
    fun fromPlaylistSource(value: PlaylistSource): String = value.name

    @TypeConverter
    fun toPlaylistSource(value: String): PlaylistSource = PlaylistSource.valueOf(value)

    @TypeConverter
    fun fromSpatialProfile(value: SpatialProfile): String = value.name

    @TypeConverter
    fun toSpatialProfile(value: String): SpatialProfile = SpatialProfile.valueOf(value)
}
