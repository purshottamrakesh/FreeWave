package com.freewave.app.playback.dsp

import android.content.Context
import android.media.AudioManager
import android.media.Spatializer
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class SpatializerStatus(
    val isApiSupported: Boolean = false,
    val isAvailable: Boolean = false,
    val isEnabled: Boolean = false,
    val isHeadTrackerAvailable: Boolean = false,
    val immersiveLevelLabel: String = "Unavailable (API < 33)",
)

/**
 * Exposes Android 13+ (API 33) hardware/system [Spatializer] availability and state safely across
 * all API levels (`minSdk 28`), complementing FreeWave's deterministic software M/S Spatializer.
 */
@Singleton
class SpatializerHelper @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val _status = MutableStateFlow(SpatializerStatus())
    val status: StateFlow<SpatializerStatus> = _status.asStateFlow()

    private var listenerRegistered = false

    init {
        refresh()
    }

    fun refresh() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            _status.value = SpatializerStatus(
                isApiSupported = false,
                immersiveLevelLabel = "Software M/S Active (API ${Build.VERSION.SDK_INT})",
            )
            return
        }
        refreshApi33()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun refreshApi33() {
        runCatching {
            val audioManager = context.getSystemService(AudioManager::class.java)
            val spatializer = audioManager?.spatializer
            if (spatializer == null) {
                _status.value = SpatializerStatus(
                    isApiSupported = true,
                    immersiveLevelLabel = "Not Present on Device",
                )
                return
            }

            if (!listenerRegistered) {
                listenerRegistered = true
                val executor = ContextCompat.getMainExecutor(context)
                spatializer.addOnSpatializerStateChangedListener(
                    executor,
                    object : Spatializer.OnSpatializerStateChangedListener {
                        override fun onSpatializerEnabledChanged(spat: Spatializer, enabled: Boolean) {
                            updateFromSpatializer(spat)
                        }

                        override fun onSpatializerAvailableChanged(spat: Spatializer, available: Boolean) {
                            updateFromSpatializer(spat)
                        }
                    },
                )
            }
            updateFromSpatializer(spatializer)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun updateFromSpatializer(spatializer: Spatializer) {
        val level = when (spatializer.immersiveAudioLevel) {
            Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_MULTICHANNEL -> "Multichannel Hardware"
            Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_OTHER -> "Spatial Effect Active"
            else -> "Stereo Software Only"
        }
        _status.value = SpatializerStatus(
            isApiSupported = true,
            isAvailable = spatializer.isAvailable,
            isEnabled = spatializer.isEnabled,
            isHeadTrackerAvailable = spatializer.isHeadTrackerAvailable,
            immersiveLevelLabel = level,
        )
    }
}
