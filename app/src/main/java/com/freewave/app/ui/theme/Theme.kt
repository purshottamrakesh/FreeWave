package com.freewave.app.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.materials.HazeMaterials
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass

private val FreeWaveDarkColors = darkColorScheme(
    primary = Color(0xFF8ECAE6),
    onPrimary = Color(0xFF001F29),
    secondary = Color(0xFFFFB703),
    background = Color(0xFF0B0D10),
    surface = Color(0xFF13161B),
    surfaceVariant = Color(0xFF1D222A),
    onBackground = Color(0xFFF3F5F8),
    onSurface = Color(0xFFF3F5F8),
)

private val FreeWaveLightColors = lightColorScheme(
    primary = Color(0xFF006782),
    secondary = Color(0xFF8C5000),
    background = Color(0xFFF7F9FC),
    surface = Color(0xFFFFFFFF),
)

@Composable
fun FreeWaveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    amoledDark: Boolean = true,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme || amoledDark) dynamicDarkColorScheme(context)
            else dynamicLightColorScheme(context)
        }
        darkTheme || amoledDark -> FreeWaveDarkColors
        else -> FreeWaveLightColors
    }

    val finalScheme = if (amoledDark && (darkTheme || amoledDark)) {
        baseScheme.copy(
            background = Color.Black,
            surface = Color(0xFF090B0E),
        )
    } else {
        baseScheme
    }

    MaterialTheme(
        colorScheme = finalScheme,
        content = content,
    )
}

/**
 * Real-time Liquid Glass modifier backed by Haze 2.2 refraction glass when a HazeState
 * is provided, layered with a subtle specular border.
 */
@Composable
fun Modifier.liquidGlass(
    hazeState: HazeState? = null,
    cornerRadius: Dp = 20.dp,
    tint: Color = Color.White,
    useRefraction: Boolean = true,
): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    val base = this.clip(shape)
    val glassLayer = if (hazeState != null) {
        if (useRefraction) {
            base.hazeGlass(
                input = HazeInput.Sources(hazeState),
                style = GlassStyle.regular,
            )
        } else {
            base.hazeBlur(
                input = HazeInput.Sources(hazeState),
                style = HazeMaterials.thin(),
            )
        }
    } else {
        base.background(
            brush = Brush.verticalGradient(
                colors = listOf(
                    tint.copy(alpha = 0.14f),
                    tint.copy(alpha = 0.06f),
                ),
            ),
        )
    }

    return glassLayer.border(
        width = 1.dp,
        brush = Brush.verticalGradient(
            colors = listOf(
                tint.copy(alpha = 0.28f),
                tint.copy(alpha = 0.08f),
            ),
        ),
        shape = shape,
    )
}
