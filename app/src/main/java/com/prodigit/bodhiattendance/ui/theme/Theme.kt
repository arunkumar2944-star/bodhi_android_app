package com.prodigit.bodhiattendance.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

val isBodhiDarkTheme: Boolean
    @Composable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f

private val LightColorScheme = lightColorScheme(
    primary = BodhiBlue,
    onPrimary = Color.White,
    primaryContainer = BodhiBlueSoft,
    onPrimaryContainer = BodhiNavy,
    secondary = BodhiTeal,
    onSecondary = Color.White,
    secondaryContainer = BodhiTealSoft,
    onSecondaryContainer = BodhiNavy,
    tertiary = BodhiNavy,
    onTertiary = Color.White,
    background = BodhiBackground,
    onBackground = BodhiText,
    surface = BodhiSurface,
    onSurface = BodhiText,
    surfaceVariant = BodhiSurfaceMuted,
    onSurfaceVariant = BodhiTextSecondary,
    outline = BodhiOutline,
    outlineVariant = BodhiOutline,
    error = BodhiError,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFB4C6FF),
    onPrimary = Color(0xFF0B2F85),
    primaryContainer = Color(0xFF1E3A6E),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFF80DCD1),
    onSecondary = Color(0xFF003D37),
    secondaryContainer = Color(0xFF123E3B),
    onSecondaryContainer = Color(0xFFB8F2E8),
    tertiary = Color(0xFF9FB8E8),
    onTertiary = Color(0xFF0E2240),
    background = Color(0xFF101827),
    onBackground = Color(0xFFF0F4FA),
    surface = Color(0xFF172234),
    onSurface = Color(0xFFF0F4FA),
    surfaceVariant = Color(0xFF233146),
    onSurfaceVariant = Color(0xFFC7D3E1),
    outline = Color(0xFF65748A),
    outlineVariant = Color(0xFF2E3E56),
    error = Color(0xFFFB7185),
    onError = Color(0xFF4C0519)
)

@Composable
fun CRMAttendanceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    // Brand consistency is important for a client-facing attendance application.
    // Do not let system wallpaper colors silently override the product's palette.
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        content = content
    )
}
