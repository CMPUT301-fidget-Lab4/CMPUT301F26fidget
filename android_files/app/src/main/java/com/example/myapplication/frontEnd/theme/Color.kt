package com.example.myapplication.frontEnd.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * The app's colour palette: forest green (primary), sage (secondary) and
 * campfire orange (tertiary), with greenish neutrals for backgrounds and cards.
 *
 * Every Material component (buttons, menus, cards, text fields) takes its colours
 * from these schemes, so changing a value here restyles the whole app.
 *
 * Citation: palette chosen with help from Claude (Anthropic), November 2026.
 */

/** Colours used when the phone is in light mode. */
val LightColors = lightColorScheme(
    primary = Color(0xFF2E6B3F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFB2F0BE),
    onPrimaryContainer = Color(0xFF00210B),

    secondary = Color(0xFF52634F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD5E8CF),
    onSecondaryContainer = Color(0xFF101F10),

    tertiary = Color(0xFF9A4A12),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDBC8),
    onTertiaryContainer = Color(0xFF331200),

    background = Color(0xFFF7FBF2),
    onBackground = Color(0xFF181D18),
    surface = Color(0xFFF7FBF2),
    onSurface = Color(0xFF181D18),
    surfaceVariant = Color(0xFFDDE5DA),
    onSurfaceVariant = Color(0xFF414941),
    outline = Color(0xFF717970),
    outlineVariant = Color(0xFFC1C9BE),

    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5EC),
    surfaceContainer = Color(0xFFEBEFE6),
    surfaceContainerHigh = Color(0xFFE6E9E1),
    surfaceContainerHighest = Color(0xFFE0E4DB)
)

/** Colours used when the phone is in dark mode. */
val DarkColors = darkColorScheme(
    primary = Color(0xFF96D5A3),
    onPrimary = Color(0xFF003917),
    primaryContainer = Color(0xFF135228),
    onPrimaryContainer = Color(0xFFB2F0BE),

    secondary = Color(0xFFB9CCB4),
    onSecondary = Color(0xFF253423),
    secondaryContainer = Color(0xFF3B4B38),
    onSecondaryContainer = Color(0xFFD5E8CF),

    tertiary = Color(0xFFFFB68A),
    onTertiary = Color(0xFF542200),
    tertiaryContainer = Color(0xFF7A3500),
    onTertiaryContainer = Color(0xFFFFDBC8),

    background = Color(0xFF101510),
    onBackground = Color(0xFFE0E4DC),
    surface = Color(0xFF101510),
    onSurface = Color(0xFFE0E4DC),
    surfaceVariant = Color(0xFF414941),
    onSurfaceVariant = Color(0xFFC1C9BE),
    outline = Color(0xFF8B9389),
    outlineVariant = Color(0xFF414941),

    surfaceContainerLowest = Color(0xFF0B0F0B),
    surfaceContainerLow = Color(0xFF181D18),
    surfaceContainer = Color(0xFF1C211C),
    surfaceContainerHigh = Color(0xFF262B26),
    surfaceContainerHighest = Color(0xFF313631)
)