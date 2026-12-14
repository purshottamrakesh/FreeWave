package com.freewave.app

import android.app.Application
import com.freewave.app.playback.dsp.AudioDspController
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class FreeWaveApp : Application() {

    // Inject on app creation so built-in EQ presets and live DSP listeners initialize eagerly.
    @Inject
    lateinit var audioDspController: AudioDspController
}
