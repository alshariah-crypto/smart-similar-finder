package com.similarfinder.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Orange = Color(0xFFFF7A1A)
val OrangeDark = Color(0xFFE65C00)
val OrangeSoft = Color(0xFFFFE8D6)

private val Light = lightColorScheme(
    primary = Orange, onPrimary = Color.White,
    primaryContainer = OrangeSoft, onPrimaryContainer = Color(0xFF4A1F00),
    secondary = Color(0xFF8A5100), tertiary = Color(0xFF1B7F5C),
    background = Color(0xFFFFFBF8), surface = Color(0xFFFFFBF8),
    surfaceVariant = Color(0xFFF6E8DD), error = Color(0xFFD32F2F)
)
private val Dark = darkColorScheme(
    primary = Color(0xFFFFA05C), onPrimary = Color(0xFF4A1F00),
    primaryContainer = Color(0xFF6A3200), onPrimaryContainer = OrangeSoft,
    background = Color(0xFF17120E), surface = Color(0xFF17120E),
    surfaceVariant = Color(0xFF2A211B), error = Color(0xFFFF8A80)
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = Typography(),
        content = content
    )
}
