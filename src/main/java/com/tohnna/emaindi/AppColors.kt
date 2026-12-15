package com.tohnna.emaindi

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.tohnna.emaindi.ui.theme.Marigold
import com.tohnna.emaindi.ui.theme.Navy
import com.tohnna.emaindi.ui.theme.Paper

/** Colours for the main app screens (Home, Settings ...). Same as the website's home.css, light and dark. */
class AppColors(
    val top: Color,
    val surface: Color,
    val paper: Color,
    val line: Color,
    val divider: Color,
    val text: Color,
    val soft: Color,
    val chipOn: Color,
    val chipOnText: Color,
    val tabOn: Color,
    val fab: Color,
    val fabText: Color,
    val danger: Color
)

val LightAppColors = AppColors(
    top = Navy, surface = Color.White, paper = Paper,
    line = Color(0xFFE3D5A6), divider = Color(0xFFF3EAD0),
    text = Navy, soft = Color(0xFF4A5470),
    chipOn = Navy, chipOnText = Color.White, tabOn = Navy,
    fab = Navy, fabText = Marigold, danger = Color(0xFFB3261E)
)

val DarkAppColors = AppColors(
    top = Color(0xFF0B1220), surface = Color(0xFF17213A), paper = Color(0xFF0E1626),
    line = Color(0xFF2A3555), divider = Color(0xFF222D4A),
    text = Color(0xFFF1F3F9), soft = Color(0xFFA5ADC4),
    chipOn = Marigold, chipOnText = Navy, tabOn = Color.White,
    fab = Marigold, fabText = Navy, danger = Color(0xFFFF8A80)
)

val OnlineGreen = Color(0xFF25D366)

/** True when the screens should be dark: the person's choice in Settings, or the phone's setting. */
@Composable
fun isDarkTheme(): Boolean {
    val system = isSystemInDarkTheme()
    return when (ThemeStore.mode) {
        ThemeMode.System -> system
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
}

fun colorsFor(dark: Boolean): AppColors = if (dark) DarkAppColors else LightAppColors
