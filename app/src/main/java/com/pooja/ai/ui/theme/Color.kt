package com.pooja.ai.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Premium JARVIS / ULTRON inspired neon palette
val NeonCyan = Color(0xFF00E5FF)
val NeonBlue = Color(0xFF2979FF)
val NeonPurple = Color(0xFF9C6BFF)
val NeonGreen = Color(0xFF2EE6A8)
val DeepNavy = Color(0xFF050816)
val NavySurface = Color(0xFF0E1730)
val NavyGlass = Color(0xFF0B1226)
val IceWhite = Color(0xFFE6F1FF)
val MutedBlue = Color(0xFF9DB4D8)
val DangerRed = Color(0xFFFF5C7A)

val LightColors = lightColorScheme(
    primary = Color(0xFF0066CC),
    secondary = Color(0xFF6A4CE0),
    tertiary = Color(0xFF0097B2),
    background = Color(0xFFF2F7FF),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE3EDFA),
    onPrimary = Color(0xFFFFFFFF),
    onSecondary = Color(0xFFFFFFFF),
    onTertiary = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0A1930),
    onSurface = Color(0xFF0A1930),
    onSurfaceVariant = Color(0xFF3E5373),
    outline = Color(0xFF7A8CA8),
    error = Color(0xFFD32F4A)
)

val DarkColors = darkColorScheme(
    primary = NeonCyan,
    secondary = NeonBlue,
    tertiary = NeonPurple,
    background = DeepNavy,
    surface = NavySurface,
    surfaceVariant = Color(0xFF162247),
    onPrimary = Color(0xFF00131A),
    onSecondary = Color(0xFFFFFFFF),
    onTertiary = Color(0xFFFFFFFF),
    onBackground = IceWhite,
    onSurface = IceWhite,
    onSurfaceVariant = MutedBlue,
    outline = Color(0xFF33456B),
    error = DangerRed
)
