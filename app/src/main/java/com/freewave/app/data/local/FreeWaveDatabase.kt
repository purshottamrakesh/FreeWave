package com.freewave.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.freewave.app.data.local.dao.EqPresetDao
import com.freewave.app.data.local.dao.HistoryDao
import com.freewave.app.data.local.dao.PlaylistDao
import com.freewave.app.data.local.dao.TrackDao
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.local.entity.PlayHistoryEntity
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistTrackCrossRef
import com.freewave.app.data.local.entity.SearchHistoryEntity
import com.freewave.app.data.local.entity.TrackEntity

@Database(
    entities = [
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        EqPresetEntity::class,
        SearchHistoryEntity::class,
        PlayHistoryEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(RoomConverters::class)
abstract class FreeWaveDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun eqPresetDao(): EqPresetDao
    abstract fun historyDao(): HistoryDao
}
