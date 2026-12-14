package com.freewave.app.playback.dsp

import com.freewave.app.data.local.BuiltInEqPresets
import com.freewave.app.data.local.entity.EqBandCodec
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.local.entity.SpatialProfile
import com.freewave.app.data.local.entity.decodedBandGains
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.UserPreferences
import com.freewave.app.data.repository.EqRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class AudioDspUiState(
    val allPresets: List<EqPresetEntity> = emptyList(),
    val effectivePreset: EqPresetEntity = BuiltInEqPresets.defaults().first(),
    val bandGains: List<Float> = List(EqBandCodec.BAND_FREQUENCIES_HZ.size) { 0f },
    val preferences: UserPreferences = UserPreferences(),
    val dynamicsStatus: DynamicsStatus = DynamicsStatus(),
    val spatializerStatus: SpatializerStatus = SpatializerStatus(),
    val statusBanner: String? = null,
)

/**
 * Coordinates live DSP preset state, transient EQ slider edits, AutoEQ `.txt` imports, and preference
 * persistence across [EqRepository], [PreferencesRepository], [SpatialAudioProcessor], and
 * [AudioEffectsController].
 */
@Singleton
class AudioDspController @Inject constructor(
    private val eqRepository: EqRepository,
    private val preferencesRepository: PreferencesRepository,
    private val spatialAudioProcessor: SpatialAudioProcessor,
    private val audioEffectsController: AudioEffectsController,
    private val spatializerHelper: SpatializerHelper,
) {
    companion object {
        const val CUSTOM_USER_PRESET_ID = "custom_eq_user"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _liveDraftPreset = MutableStateFlow<EqPresetEntity?>(null)
    private val _statusBanner = MutableStateFlow<String?>(null)

    val spectrum: StateFlow<AudioSpectrumSnapshot> = spatialAudioProcessor.spectrum

    private val baseStateFlow = combine(
        eqRepository.observeAllPresets(),
        eqRepository.observeActivePreset(),
        _liveDraftPreset,
        preferencesRepository.preferences,
    ) { all, active, draft, prefs ->
        Quad(all, active ?: BuiltInEqPresets.defaults().first(), draft, prefs)
    }

    val uiState: StateFlow<AudioDspUiState> = combine(
        baseStateFlow,
        audioEffectsController.status,
        spatializerHelper.status,
        _statusBanner,
    ) { quad, dynStatus, spatStatus, banner ->
        val effective = quad.draft ?: quad.active
        AudioDspUiState(
            allPresets = quad.all,
            effectivePreset = effective,
            bandGains = effective.decodedBandGains(),
            preferences = quad.prefs,
            dynamicsStatus = dynStatus,
            spatializerStatus = spatStatus,
            statusBanner = banner,
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = AudioDspUiState(),
    )

    init {
        scope.launch {
            eqRepository.ensureSeeded()
        }
        scope.launch {
            combine(
                eqRepository.observeActivePreset(),
                _liveDraftPreset,
            ) { active, draft ->
                draft ?: active
            }.collect { preset ->
                if (preset != null) {
                    applyImmediateToEngines(preset)
                }
            }
        }
    }

    fun selectPreset(presetId: String) {
        _liveDraftPreset.value = null
        _statusBanner.value = null
        scope.launch {
            eqRepository.ensureSeeded()
            eqRepository.selectPreset(presetId)
        }
    }

    fun updateDraftBand(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in EqBandCodec.BAND_FREQUENCIES_HZ.indices) return
        mutateDraft { current ->
            val updated = current.decodedBandGains().toMutableList()
            updated[bandIndex] = gainDb.coerceIn(-15f, 15f)
            current.copy(bandGainsJson = EqBandCodec.encode(updated))
        }
    }

    fun updateDraftPreAmp(preAmpDb: Float) {
        mutateDraft { current ->
            current.copy(preAmpDb = preAmpDb.coerceIn(-15f, 15f))
        }
    }

    fun updateDraftSpatial(stereoWidth: Float, crossfeedLevel: Float) {
        mutateDraft { current ->
            current.copy(
                stereoWidth = stereoWidth.coerceIn(0f, 1.75f),
                crossfeedLevel = crossfeedLevel.coerceIn(0f, 0.85f),
            )
        }
    }

    fun setCompressorEnabled(enabled: Boolean) {
        mutateDraft { current ->
            current.copy(compressorEnabled = enabled)
        }
        commitDraftChanges()
    }

    fun commitDraftChanges() {
        val draft = _liveDraftPreset.value ?: return
        val targetEntity = if (draft.isBuiltIn || draft.id.startsWith("builtin_")) {
            draft.copy(
                id = CUSTOM_USER_PRESET_ID,
                name = "Custom Profile",
                isBuiltIn = false,
                spatialProfile = SpatialProfile.CUSTOM,
            )
        } else {
            draft
        }
        scope.launch {
            eqRepository.savePreset(targetEntity)
            eqRepository.selectPreset(targetEntity.id)
            _liveDraftPreset.value = null
        }
    }

    fun savePresetAs(customName: String) {
        val cleanName = customName.trim().ifBlank { "Custom Preset" }
        val base = _liveDraftPreset.value ?: uiState.value.effectivePreset
        val entity = base.copy(
            id = "custom:${System.currentTimeMillis()}",
            name = cleanName,
            isBuiltIn = false,
            spatialProfile = SpatialProfile.CUSTOM,
        )
        scope.launch {
            eqRepository.savePreset(entity)
            eqRepository.selectPreset(entity.id)
            _liveDraftPreset.value = null
            _statusBanner.value = "Saved \"$cleanName\""
        }
    }

    fun deleteCustomPreset(presetId: String) {
        scope.launch {
            val deleted = eqRepository.deleteCustomPreset(presetId)
            if (deleted) {
                _liveDraftPreset.value = null
                _statusBanner.value = "Deleted custom preset"
            }
        }
    }

    fun resetActiveToFlat() {
        _liveDraftPreset.value = null
        selectPreset(BuiltInEqPresets.FLAT_ID)
    }

    fun importAutoEqContent(fileName: String, content: String) {
        val parsedResult = AutoEqParser.parse(fileName, content)
        parsedResult.onSuccess { parsed ->
            val currentSpatial = uiState.value.effectivePreset
            val entity = parsed.toEntity(idSeed = "${parsed.name}:${parsed.sourceFormat}:${parsed.bandGains.hashCode()}")
                .copy(
                    stereoWidth = currentSpatial.stereoWidth,
                    crossfeedLevel = currentSpatial.crossfeedLevel,
                )
            scope.launch {
                eqRepository.savePreset(entity)
                eqRepository.selectPreset(entity.id)
                _liveDraftPreset.value = null
                _statusBanner.value = "Imported ${parsed.name} (${parsed.sourceFormat})"
            }
        }.onFailure { err ->
            _statusBanner.value = err.message ?: "Unable to parse AutoEQ file"
        }
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun setSkipSilence(enabled: Boolean) {
        scope.launch { preferencesRepository.setSkipSilence(enabled) }
    }

    fun setCrossfadeMs(crossfadeMs: Int) {
        scope.launch { preferencesRepository.setCrossfadeMs(crossfadeMs) }
    }

    fun setReplayGain(enabled: Boolean, targetLufs: Float) {
        scope.launch { preferencesRepository.setReplayGain(enabled, targetLufs) }
    }

    private fun mutateDraft(transform: (EqPresetEntity) -> EqPresetEntity) {
        val base = _liveDraftPreset.value ?: uiState.value.effectivePreset
        val updated = transform(base)
        _liveDraftPreset.value = updated
        applyImmediateToEngines(updated)
    }

    private fun applyImmediateToEngines(preset: EqPresetEntity) {
        spatialAudioProcessor.updateSpatialParams(
            width = preset.stereoWidth,
            crossfeed = preset.crossfeedLevel,
        )
        audioEffectsController.applyPreset(preset)
    }

    private data class Quad(
        val all: List<EqPresetEntity>,
        val active: EqPresetEntity,
        val draft: EqPresetEntity?,
        val prefs: UserPreferences,
    )
}
