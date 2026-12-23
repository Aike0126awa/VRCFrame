@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.vrcframe.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = Color(0xFF4848B4),
    primaryContainer = Color(0xFFE2DFFF),
    onPrimaryContainer = Color(0xFF302E94),
    surface = Color(0xFFFAF8FF),
    surfaceContainer = Color(0xFFEFEDFA),
    surfaceContainerLow = Color(0xFFF5F3FF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFC2C1FF),
    onPrimary = Color(0xFF181176),
    primaryContainer = Color(0xFF353499),
    onPrimaryContainer = Color(0xFFE2DFFF),
    surface = Color(0xFF13131C),
    surfaceContainer = Color(0xFF20202C),
    surfaceContainerLow = Color(0xFF1B1B25),
)

@Composable
fun VrcFrameTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
