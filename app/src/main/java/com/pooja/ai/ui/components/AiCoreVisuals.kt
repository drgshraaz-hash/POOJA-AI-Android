package com.pooja.ai.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.pooja.ai.ui.theme.DangerRed
import com.pooja.ai.ui.theme.NeonBlue
import com.pooja.ai.ui.theme.NeonCyan
import com.pooja.ai.ui.theme.NeonGreen
import com.pooja.ai.ui.theme.NeonPurple
import kotlin.math.PI
import kotlin.math.sin

enum class AiUiState {
    IDLE,
    WAKE_WORD,
    LISTENING,
    PROCESSING,
    SPEAKING,
    ERROR
}

@Composable
fun AiCoreOrb(
    state: AiUiState,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "ai_core")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse"
    )
    val breath by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath"
    )

    val glowColor = when (state) {
        AiUiState.WAKE_WORD -> NeonGreen
        AiUiState.LISTENING -> NeonCyan
        AiUiState.PROCESSING -> NeonPurple
        AiUiState.SPEAKING -> NeonBlue
        AiUiState.ERROR -> DangerRed
        AiUiState.IDLE -> Color(0xFF3FA9FF)
    }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val coreRadius = size.minDimension * 0.265f * breath
        val ringRadius = size.minDimension * 0.37f

        // Outer ambient glow
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(glowColor.copy(alpha = 0.38f), Color.Transparent),
                center = center,
                radius = size.minDimension * 0.62f
            ),
            radius = size.minDimension * 0.62f,
            center = center
        )

        // Listening ripples
        if (state == AiUiState.LISTENING) {
            for (i in 0 until 3) {
                val frac = (pulse + i / 3f) % 1f
                val rippleRadius = coreRadius * (1.15f + frac * 1.25f)
                drawCircle(
                    color = NeonCyan.copy(alpha = (1f - frac) * 0.45f),
                    radius = rippleRadius,
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }

        // Wake-word waiting: slow calm breathing ring
        if (state == AiUiState.WAKE_WORD) {
            val frac = pulse
            drawCircle(
                color = NeonGreen.copy(alpha = (1f - frac) * 0.50f),
                radius = coreRadius * (1.25f + frac * 0.55f),
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )
            drawCircle(
                color = NeonCyan.copy(alpha = (1f - frac) * 0.28f),
                radius = coreRadius * (1.55f + frac * 0.80f),
                center = center,
                style = Stroke(width = 1.5.dp.toPx())
            )
        }

        // Idle / speaking subtle pulse ring
        val pulseAlpha = when (state) {
            AiUiState.SPEAKING -> 0.55f
            AiUiState.ERROR -> 0.65f
            else -> 0.28f
        }
        drawCircle(
            color = glowColor.copy(alpha = (1f - pulse) * pulseAlpha),
            radius = coreRadius * (1.2f + pulse * 0.65f),
            center = center,
            style = Stroke(width = 1.5.dp.toPx())
        )

        // Outer rotating holographic arcs
        rotate(degrees = rotation, pivot = center) {
            drawArc(
                color = NeonCyan.copy(alpha = 0.85f),
                startAngle = 0f,
                sweepAngle = 80f,
                useCenter = false,
                topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                size = Size(ringRadius * 2f, ringRadius * 2f),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = NeonBlue.copy(alpha = 0.75f),
                startAngle = 130f,
                sweepAngle = 55f,
                useCenter = false,
                topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                size = Size(ringRadius * 2f, ringRadius * 2f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = NeonPurple.copy(alpha = 0.8f),
                startAngle = 225f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                size = Size(ringRadius * 2f, ringRadius * 2f),
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = Color.White.copy(alpha = 0.55f),
                startAngle = 315f,
                sweepAngle = 18f,
                useCenter = false,
                topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                size = Size(ringRadius * 2f, ringRadius * 2f),
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // Secondary counter-rotating inner tick ring
        val innerRingRadius = size.minDimension * 0.32f
        rotate(degrees = -rotation * 1.6f, pivot = center) {
            for (i in 0 until 4) {
                drawArc(
                    color = glowColor.copy(alpha = 0.6f),
                    startAngle = i * 90f + 15f,
                    sweepAngle = 38f,
                    useCenter = false,
                    topLeft = Offset(center.x - innerRingRadius, center.y - innerRingRadius),
                    size = Size(innerRingRadius * 2f, innerRingRadius * 2f),
                    style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        // Processing / understanding scanner arc
        if (state == AiUiState.PROCESSING) {
            val scanRadius = coreRadius * 1.38f
            rotate(degrees = rotation * 3f, pivot = center) {
                drawArc(
                    color = NeonPurple.copy(alpha = 0.9f),
                    startAngle = 0f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(center.x - scanRadius, center.y - scanRadius),
                    size = Size(scanRadius * 2f, scanRadius * 2f),
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        // 3D-style holographic sphere
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFFF2FDFF),
                    glowColor,
                    Color(0xFF1B2E7A),
                    Color(0xFF070B1F)
                ),
                center = Offset(center.x - coreRadius * 0.32f, center.y - coreRadius * 0.38f),
                radius = coreRadius * 1.55f
            ),
            radius = coreRadius,
            center = center
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.6f),
            radius = coreRadius,
            center = center,
            style = Stroke(width = 1.5.dp.toPx())
        )

        // Bright core nucleus
        val nucleusRadius = coreRadius * (0.34f + pulse * 0.08f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = 0.95f), glowColor.copy(alpha = 0.65f), Color.Transparent),
                center = center,
                radius = nucleusRadius * 1.8f
            ),
            radius = nucleusRadius * 1.8f,
            center = center
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.9f),
            radius = nucleusRadius * 0.5f,
            center = center
        )
    }
}

@Composable
fun AudioWaveform(
    state: AiUiState,
    modifier: Modifier = Modifier,
    barCount: Int = 34,
    color: Color = NeonCyan
) {
    val transition = rememberInfiniteTransition(label = "waveform")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(62.dp)
    ) {
        val barWidth = size.width / (barCount * 1.75f)
        val gap = barWidth * 0.75f
        val totalWidth = barCount * barWidth + (barCount - 1) * gap
        val startX = (size.width - totalWidth) / 2f
        val centerY = size.height / 2f

        val baseAmplitude = when (state) {
            AiUiState.SPEAKING -> 0.95f
            AiUiState.LISTENING -> 0.6f
            AiUiState.PROCESSING -> 0.38f
            AiUiState.WAKE_WORD -> 0.22f
            AiUiState.ERROR -> 0.12f
            AiUiState.IDLE -> 0.17f
        }
        val barColors = when (state) {
            AiUiState.WAKE_WORD -> listOf(NeonGreen, NeonCyan.copy(alpha = 0.9f))
            AiUiState.ERROR -> listOf(DangerRed, DangerRed.copy(alpha = 0.7f))
            else -> listOf(NeonCyan, NeonBlue.copy(alpha = 0.9f))
        }

        for (i in 0 until barCount) {
            val envelope = if (barCount > 1) {
                sin(PI * i / (barCount - 1)).toFloat().coerceAtLeast(0.18f)
            } else 1f
            val wave = (sin(phase + i * 0.55f) + 1f) / 2f
            val amplitude = (baseAmplitude * envelope * (0.35f + 0.65f * wave))
                .coerceAtLeast(0.05f)
            val barHeight = size.height * amplitude
            val x = startX + i * (barWidth + gap)
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = barColors,
                    startY = centerY - barHeight / 2f,
                    endY = centerY + barHeight / 2f
                ),
                topLeft = Offset(x, centerY - barHeight / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
