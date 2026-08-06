package com.paruh.maxmath.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1B5E8A),
    secondary = Color(0xFF4A7C59),
    tertiary = Color(0xFF8A5A1B),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FCBFF),
    secondary = Color(0xFFA5D6A7),
    tertiary = Color(0xFFFFCC80),
)

@Composable
fun MaxMathTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
