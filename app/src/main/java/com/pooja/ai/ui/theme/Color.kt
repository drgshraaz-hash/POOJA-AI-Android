package com.pooja.ai.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

val LightPrimary = Color(0xFF0288D1)
val LightSecondary = Color(0xFFB3E5FC)
val LightBackground = Color(0xFFF0F8FF)
val LightSurface = Color(0xFFFFFFFF)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightOnSurface = Color(0xFF01579B)

val LightColors = lightColorScheme(
    primary = LightPrimary,
    secondary = LightSecondary,
    background = LightBackground,
    surface = LightSurface,
    onPrimary = LightOnPrimary,
    onSurface = LightOnSurface
)

val DarkColors = darkColorScheme(
    primary = Color(0xFF81D4FA),
    secondary = Color(0xFF0288D1),
    background = Color(0xFF121212),
    surface = Color(0xFF1E1E1E),
    onPrimary = Color(0xFF000000),
    onSurface = Color(0xFFFFFFFF)
)
