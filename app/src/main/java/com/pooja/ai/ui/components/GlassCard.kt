package com.pooja.ai.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pooja.ai.ui.theme.DeepNavy
import com.pooja.ai.ui.theme.NeonBlue
import com.pooja.ai.ui.theme.NeonCyan
import com.pooja.ai.ui.theme.NeonPurple

@Composable
fun isDarkPremiumTheme(): Boolean =
    MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    contentPadding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val dark = isDarkPremiumTheme()
    val shape = RoundedCornerShape(cornerRadius)
    val background = if (dark) {
        Brush.linearGradient(listOf(Color(0xB3141E3C), Color(0x990A1024)))
    } else {
        Brush.linearGradient(listOf(Color(0xE6FFFFFF), Color(0xCCEAF3FF)))
    }
    val border = if (dark) {
        Brush.linearGradient(
            listOf(
                NeonCyan.copy(alpha = 0.45f),
                NeonPurple.copy(alpha = 0.22f),
                NeonCyan.copy(alpha = 0.12f)
            )
        )
    } else {
        Brush.linearGradient(
            listOf(
                NeonBlue.copy(alpha = 0.45f),
                NeonPurple.copy(alpha = 0.28f),
                NeonBlue.copy(alpha = 0.16f)
            )
        )
    }
    Column(
        modifier = modifier
            .clip(shape)
            .background(background)
            .border(width = 1.dp, brush = border, shape = shape)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun PremiumBackground(content: @Composable BoxScope.() -> Unit) {
    val dark = isDarkPremiumTheme()
    val gradient = if (dark) {
        listOf(Color(0xFF03050D), Color(0xFF07102A), DeepNavy)
    } else {
        listOf(Color(0xFFF8FBFF), Color(0xFFE9F2FF), Color(0xFFF2F7FF))
    }
    val cyanGlow = if (dark) 0.16f else 0.10f
    val purpleGlow = if (dark) 0.14f else 0.08f
    val blueGlow = if (dark) 0.12f else 0.07f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(gradient))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(NeonCyan.copy(alpha = cyanGlow), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.30f),
                    radius = w * 0.85f
                ),
                radius = w * 0.85f,
                center = Offset(w * 0.5f, h * 0.30f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(NeonPurple.copy(alpha = purpleGlow), Color.Transparent),
                    center = Offset(w * 0.88f, h * 0.78f),
                    radius = w * 0.65f
                ),
                radius = w * 0.65f,
                center = Offset(w * 0.88f, h * 0.78f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(NeonBlue.copy(alpha = blueGlow), Color.Transparent),
                    center = Offset(w * 0.08f, h * 0.68f),
                    radius = w * 0.55f
                ),
                radius = w * 0.55f,
                center = Offset(w * 0.08f, h * 0.68f)
            )
        }
        content()
    }
}
