package com.freewave.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.freewave.app.data.local.BuiltInEqPresets
import com.freewave.app.data.local.FreeWaveDatabase
import com.freewave.app.data.local.dao.EqPresetDao
import com.freewave.app.data.local.dao.HistoryDao
import com.freewave.app.data.local.dao.PlaylistDao
import com.freewave.app.data.local.dao.SpotifyCatalogDao
import com.freewave.app.data.local.dao.TrackDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Provider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(
        @ApplicationContext context: Context,
        eqPresetDaoProvider: Provider<EqPresetDao>,
    ): FreeWaveDatabase {
        return Room.databaseBuilder(
            context,
            FreeWaveDatabase::class.java,
            "freewave.db",
        )
            .addMigrations(FreeWaveDatabase.MIGRATION_1_2)
            .addCallback(
                object : RoomDatabase.Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                            eqPresetDaoProvider.get().upsertAll(BuiltInEqPresets.defaults())
                        }
                    }
                },
            )
            .build()
    }

    @Provides
    fun provideTrackDao(database: FreeWaveDatabase): TrackDao = database.trackDao()

    @Provides
    fun providePlaylistDao(database: FreeWaveDatabase): PlaylistDao = database.playlistDao()

    @Provides
    fun provideEqPresetDao(database: FreeWaveDatabase): EqPresetDao = database.eqPresetDao()

    @Provides
    fun provideHistoryDao(database: FreeWaveDatabase): HistoryDao = database.historyDao()

    @Provides
    fun provideSpotifyCatalogDao(database: FreeWaveDatabase): SpotifyCatalogDao = database.spotifyCatalogDao()

    @Provides
    @Singleton
    fun providePreferencesDataStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> {
        return PreferenceDataStoreFactory.create(
            produceFile = { context.preferencesDataStoreFile("freewave_settings") },
        )
    }
}
