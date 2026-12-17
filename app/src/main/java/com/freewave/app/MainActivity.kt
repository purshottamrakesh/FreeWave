package com.freewave.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.UserPreferences
import com.freewave.app.playback.service.FreeWaveDownloadService
import com.freewave.app.ui.navigation.FreeWaveShell
import com.freewave.app.ui.theme.FreeWaveTheme
import com.freewave.app.update.AppUpdateManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    private var openDownloadsSignalState = mutableIntStateOf(0)
    private var openUpdateSignalState = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeIntentExtras(intent)
        setContent {
            val prefs by preferencesRepository.preferences
                .collectAsStateWithLifecycle(initialValue = UserPreferences())
            FreeWaveTheme(
                amoledDark = prefs.amoledDark,
                dynamicColor = prefs.dynamicColor,
            ) {
                FreeWaveShell(
                    openDownloadsSignal = openDownloadsSignalState.intValue,
                    openUpdateSignal = openUpdateSignalState.intValue,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIntentExtras(intent)
    }

    private fun consumeIntentExtras(intent: Intent?) {
        if (intent?.getBooleanExtra(FreeWaveDownloadService.EXTRA_OPEN_DOWNLOADS_TAB, false) == true) {
            openDownloadsSignalState.intValue += 1
            intent.removeExtra(FreeWaveDownloadService.EXTRA_OPEN_DOWNLOADS_TAB)
        }
        if (intent?.getBooleanExtra(AppUpdateManager.EXTRA_OPEN_UPDATE_DIALOG, false) == true) {
            openUpdateSignalState.intValue += 1
            intent.removeExtra(AppUpdateManager.EXTRA_OPEN_UPDATE_DIALOG)
        }
    }
}
