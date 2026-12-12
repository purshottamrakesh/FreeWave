package com.freewave.app.data.repository

import com.freewave.app.data.local.BuiltInEqPresets
import com.freewave.app.data.local.dao.EqPresetDao
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.preferences.PreferencesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EqRepository @Inject constructor(
    private val eqPresetDao: EqPresetDao,
    private val preferencesRepository: PreferencesRepository,
) {
    fun observeAllPresets(): Flow<List<EqPresetEntity>> = eqPresetDao.observeAll()

    fun observeActivePreset(): Flow<EqPresetEntity?> = combine(
        eqPresetDao.observeAll(),
        preferencesRepository.preferences,
    ) { presets, prefs ->
        presets.find { it.id == prefs.activeEqPresetId }
            ?: presets.find { it.id == BuiltInEqPresets.FLAT_ID }
            ?: presets.firstOrNull()
    }

    suspend fun ensureSeeded() {
        if (eqPresetDao.count() == 0) {
            eqPresetDao.upsertAll(BuiltInEqPresets.defaults())
        }
    }

    suspend fun selectPreset(presetId: String) {
        preferencesRepository.setActiveEqPresetId(presetId)
    }

    suspend fun savePreset(preset: EqPresetEntity) {
        eqPresetDao.upsert(preset)
    }

    suspend fun deleteCustomPreset(presetId: String): Boolean {
        val deleted = eqPresetDao.deleteCustom(presetId) > 0
        if (deleted) {
            preferencesRepository.setActiveEqPresetId(BuiltInEqPresets.FLAT_ID)
        }
        return deleted
    }
}
