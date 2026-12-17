package com.freewave.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.freewave.app.data.local.dao.EqPresetDao
import com.freewave.app.data.local.dao.HistoryDao
import com.freewave.app.data.local.dao.PlaylistDao
import com.freewave.app.data.local.dao.SpotifyCatalogDao
import com.freewave.app.data.local.dao.TrackDao
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.local.entity.PlayHistoryEntity
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistTrackCrossRef
import com.freewave.app.data.local.entity.SearchHistoryEntity
import com.freewave.app.data.local.entity.SpotifyAlbumEntity
import com.freewave.app.data.local.entity.SpotifyArtistEntity
import com.freewave.app.data.local.entity.TrackEntity

@Database(
    entities = [
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        EqPresetEntity::class,
        SearchHistoryEntity::class,
        PlayHistoryEntity::class,
        SpotifyArtistEntity::class,
        SpotifyAlbumEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
@TypeConverters(RoomConverters::class)
abstract class FreeWaveDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun eqPresetDao(): EqPresetDao
    abstract fun historyDao(): HistoryDao
    abstract fun spotifyCatalogDao(): SpotifyCatalogDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN previewUrl TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_spotifyId ON tracks(spotifyId)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS spotify_artists (
                        id TEXT NOT NULL PRIMARY KEY,
                        spotifyArtistId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        artworkUrl TEXT,
                        genresJson TEXT NOT NULL,
                        followers INTEGER NOT NULL,
                        syncedAt INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_spotify_artists_spotifyArtistId ON spotify_artists(spotifyArtistId)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS spotify_albums (
                        id TEXT NOT NULL PRIMARY KEY,
                        spotifyAlbumId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        artists TEXT NOT NULL,
                        artworkUrl TEXT,
                        releaseYear TEXT,
                        trackCount INTEGER NOT NULL,
                        syncedAt INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_spotify_albums_spotifyAlbumId ON spotify_albums(spotifyAlbumId)",
                )
            }
        }
    }
}
