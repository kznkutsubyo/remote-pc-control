package com.pcphoneremote.app.ui.theme

import androidx.compose.ui.graphics.Color

data class RemoteThemePalette(
    val isLight: Boolean,
    val bg: Color,
    val surface1: Color,
    val surface2: Color,
    val surfaceGlass: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentSecondary: Color,
    val success: Color,
    val warning: Color,
    val danger: Color
)

fun buildRemotePalette(light: Boolean, index: Int): RemoteThemePalette {
    val darkAccents = listOf(
        Color(0xFF6D5EF6), // Violet
        Color(0xFF34D399), // Mint
        Color(0xFF5EEAD4), // Teal
        Color(0xFFFBBF24), // Amber
        Color(0xFFFB7185)  // Rose
    )
    val lightAccents = listOf(
        Color(0xFF5446E5),
        Color(0xFF059669),
        Color(0xFF0D9488),
        Color(0xFFD97706),
        Color(0xFFE11D48)
    )
    val safeIdx = index.coerceIn(0, 4)
    val accent = if (light) lightAccents[safeIdx] else darkAccents[safeIdx]
    val accent2 = if (light) Color(0xFF0D9488) else Color(0xFF5EEAD4)
    return if (light) {
        RemoteThemePalette(
            isLight = true,
            bg = Color(0xFFF3F4FA),
            surface1 = Color(0xFFFFFFFF),
            surface2 = Color(0xFFE8EBF5),
            surfaceGlass = Color(0xE6FFFFFF),
            border = Color(0xFFD8DDF0),
            textPrimary = Color(0xFF111322),
            textSecondary = Color(0xFF5F6680),
            accent = accent,
            accentSecondary = accent2,
            success = Color(0xFF059669),
            warning = Color(0xFFD97706),
            danger = Color(0xFFE11D48)
        )
    } else {
        RemoteThemePalette(
            isLight = false,
            bg = Color(0xFF08090D),
            surface1 = Color(0xFF121420),
            surface2 = Color(0xFF1A1D2E),
            surfaceGlass = Color(0xCC1A1D2E),
            border = Color(0xFF23273B),
            textPrimary = Color(0xFFF4F6FC),
            textSecondary = Color(0xFF98A1BD),
            accent = accent,
            accentSecondary = accent2,
            success = Color(0xFF34D399),
            warning = Color(0xFFFBBF24),
            danger = Color(0xFFFB7185)
        )
    }
}
