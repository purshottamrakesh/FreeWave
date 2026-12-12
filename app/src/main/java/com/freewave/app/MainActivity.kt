package com.freewave.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.UserPreferences
import com.freewave.app.ui.navigation.FreeWaveShell
import com.freewave.app.ui.theme.FreeWaveTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs by preferencesRepository.preferences
                .collectAsStateWithLifecycle(initialValue = UserPreferences())
            FreeWaveTheme(
                amoledDark = prefs.amoledDark,
                dynamicColor = prefs.dynamicColor,
            ) {
                FreeWaveShell()
            }
        }
    }
}
