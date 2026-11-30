package com.example.myapplication.frontEnd.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * The app's Material theme.
 *
 * Uses the app's own forest-green palette ([LightColors] / [DarkColors]) and follows
 * the phone's light or dark mode. Dynamic colour (copying the wallpaper's colours on
 * Android 12+) is off by default so the app looks the same on every device; pass
 * dynamicColor = true to turn it back on.
 *
 * @param darkTheme Whether to use the dark palette; follows the phone by default.
 * @param dynamicColor Whether to use the wallpaper-based colours where available.
 */
@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}