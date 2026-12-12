package com.freewave.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.freewave.app.ui.navigation.FreeWaveShell
import com.freewave.app.ui.theme.FreeWaveTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FreeWaveTheme(amoledDark = true) {
                FreeWaveShell()
            }
        }
    }
}
