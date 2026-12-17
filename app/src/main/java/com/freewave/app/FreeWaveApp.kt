package com.freewave.app

import android.app.Application
import com.freewave.app.playback.dsp.AudioDspController
import com.freewave.app.update.AppUpdateManager
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class FreeWaveApp : Application() {

    // Inject on app creation so built-in EQ presets and live DSP listeners initialize eagerly.
    @Inject
    lateinit var audioDspController: AudioDspController

    @Inject
    lateinit var appUpdateManager: AppUpdateManager

    override fun onCreate() {
        super.onCreate()
        appUpdateManager.scheduleDailyBackgroundChecks()
        appUpdateManager.triggerThrottledLaunchCheck()
    }
}
