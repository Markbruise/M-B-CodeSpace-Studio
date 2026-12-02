package com.markbruise.codespace.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import com.markbruise.codespace.core.model.ThemeMode

@Composable
fun StudioTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val useDarkColors =
        when (themeMode) {
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }

    val darkScheme = darkColorScheme(
        primary = Color(0xFF80CBC4),
        onPrimary = Color(0xFF062C2A),
        primaryContainer = Color(0xFF164C49),
        onPrimaryContainer = Color(0xFFB2DFDB),
        secondary = Color(0xFF82AAFF),
        background = Color(0xFF0D1117),
        surface = Color(0xFF161B22),
        surfaceVariant = Color(0xFF202833),
        outlineVariant = Color(0xFF374151),
    )
    val lightScheme = lightColorScheme(
        primary = Color(0xFF006B63),
        primaryContainer = Color(0xFFB2DFDB),
        secondary = Color(0xFF315DA8),
        background = Color(0xFFF4F6F8),
        surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFE7EBF0),
    )
    MaterialTheme(
        colorScheme = if (useDarkColors) darkScheme else lightScheme,
        content = content,
    )
}
