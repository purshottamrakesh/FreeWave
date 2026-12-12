package com.freewave.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.freewave.app.data.local.entity.EqPresetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface EqPresetDao {
    @Query("SELECT * FROM eq_presets ORDER BY isBuiltIn DESC, name ASC")
    fun observeAll(): Flow<List<EqPresetEntity>>

    @Query("SELECT * FROM eq_presets WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): EqPresetEntity?

    @Upsert
    suspend fun upsert(preset: EqPresetEntity)

    @Upsert
    suspend fun upsertAll(presets: List<EqPresetEntity>)

    @Query("DELETE FROM eq_presets WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustom(id: String): Int

    @Query("SELECT COUNT(*) FROM eq_presets")
    suspend fun count(): Int
}
