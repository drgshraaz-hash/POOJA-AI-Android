package com.pooja.ai.ui.components

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pooja.ai.assistant.AssistantMode
import com.pooja.ai.assistant.AvatarExpressions
import com.pooja.ai.assistant.PoojaAssistantState
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Inputs to the single centralized 2D avatar state controller (pure/testable). */
data class Avatar2DInput(
    val mode: AssistantMode = AssistantMode.OFF,
    val expression: String = AvatarExpressions.NEUTRAL,
    val ttsActive: Boolean = false,
    val ttsAmplitude: Float = 0f,
    val serviceActive: Boolean = false,
    val recognitionActive: Boolean = false,
    val isPaused: Boolean = false
)

/** Fully derived visual parameters rendered by [Animated2DAvatar]. */
data class Avatar2DVisualState(
    val mood: String,
    val mode: AssistantMode,
    val speaking: Boolean,
    val listening: Boolean,
    val thinking: Boolean,
    val paused: Boolean,
    val error: Boolean,
    val mouthOpen: Float,
    val eyeOpen: Float,
    val headTiltDegrees: Float,
    val headBob: Float,
    val bodySway: Float,
    val hairSway: Float,
    val blush: Float,
    val glow: Float,
    val browLift: Float,
    val smile: Float,
    val statusLabel: String
)

/**
 * Centralized state controller for the animated 2D female avatar.
 * All visuals (blink, breath, head tilt, expression, lip-sync, glow) derive
 * from real assistant/TTS state — never from random or fabricated speech flags.
 */
object Avatar2DStateController {

    private val ROMANTIC_MOODS = setOf(
        AvatarExpressions.SHY,
        AvatarExpressions.ROMANTIC,
        AvatarExpressions.PLAYFUL
    )

    fun sanitizeMood(raw: String?): String {
        val normalized = raw?.trim()?.lowercase() ?: return AvatarExpressions.NEUTRAL
        return if (normalized in AvatarExpressions.ALL) normalized else AvatarExpressions.NEUTRAL
    }

    fun derive(
        input: Avatar2DInput,
        intensity: Float = 1f,
        voiceSync: Boolean = true,
        backgroundFx: Boolean = true,
        clockMs: Long = SystemClock.uptimeMillis()
    ): Avatar2DVisualState {
        val clampedIntensity = intensity.coerceIn(0.4f, 1.6f)
        val t = clockMs / 1000.0

        val listening = !input.isPaused && input.mode == AssistantMode.LISTENING && input.recognitionActive
        val thinking = input.mode == AssistantMode.UNDERSTANDING || input.mode == AssistantMode.THINKING
        val error = input.mode == AssistantMode.ERROR
        val speaking = input.ttsActive && input.mode == AssistantMode.SPEAKING ||
            (input.ttsActive && !input.isPaused)
        val paused = input.isPaused

        val baseMood = sanitizeMood(input.expression)
        val mood = when {
            error -> AvatarExpressions.SERIOUS
            paused || input.mode == AssistantMode.OFF -> AvatarExpressions.NEUTRAL
            listening -> if (baseMood == AvatarExpressions.NEUTRAL) AvatarExpressions.ATTENTIVE else baseMood
            else -> baseMood
        }

        val blinkCycleMs = 4200L
        val blinkPhase = (clockMs % blinkCycleMs) / blinkCycleMs.toDouble()
        val blinking = blinkPhase > 0.955
        val eyeOpen = when {
            paused || error -> 0.72f
            blinking -> 0.08f
            listening -> 0.96f
            mood == AvatarExpressions.SHY || mood == AvatarExpressions.ROMANTIC -> 0.86f
            else -> 0.92f
        }

        val amplitude = input.ttsAmplitude.coerceIn(0f, 1f)
        val speechCarrier = if (voiceSync) {
            amplitude
        } else {
            if (speaking) 0.22f + 0.22f * abs(sin(t * 7.0)).toFloat() else 0f
        }
        val syllable = if (speaking) 0.75f + 0.25f * abs(sin(t * 11.5 + 0.6)).toFloat() else 0f
        // Lip-sync is driven purely by real TTS amplitude when voiceSync is on:
        // silent playback keeps the mouth closed; loud syllables open wider.
        val mouthOpen = if (speaking) {
            (speechCarrier * 0.95f * syllable).coerceIn(0f, 1f)
        } else {
            0f
        }

        val smile = when (mood) {
            AvatarExpressions.HAPPY, AvatarExpressions.LAUGH, AvatarExpressions.PLAYFUL -> 0.92f
            AvatarExpressions.ROMANTIC, AvatarExpressions.SHY -> 0.72f
            AvatarExpressions.EMPATHETIC -> 0.48f
            AvatarExpressions.ATTENTIVE -> 0.42f
            AvatarExpressions.SERIOUS -> 0.14f
            else -> 0.36f
        }
        val browLift = when {
            thinking -> 0.7f
            listening -> 0.55f
            mood == AvatarExpressions.HAPPY || mood == AvatarExpressions.LAUGH -> 0.5f
            error -> -0.35f
            mood == AvatarExpressions.SERIOUS -> -0.2f
            else -> 0.18f
        } + if (speaking) 0.14f * amplitude else 0f

        val breath = sin(t * 1.7).toFloat()
        val sway = sin(t * 0.85).toFloat()
        val headNod = if (speaking) sin(t * 5.2).toFloat() * 0.18f * amplitude else 0f
        val tiltDirection = when {
            mood == AvatarExpressions.SHY || mood == AvatarExpressions.ROMANTIC -> -1f
            listening -> 1f
            else -> 0f
        }
        val headTilt = (sway * 2.4f + headNod * 3.2f + tiltDirection * 2.8f + if (thinking) -3.5f else 0f) * clampedIntensity
        val headBob = (breath * 2.6f + headNod * 3.6f) * clampedIntensity
        val bodySway = (sway * 2.0f) * clampedIntensity
        val hairSway = (sin(t * 1.25 + 0.4).toFloat() * 3.6f + sway * 1.4f) * clampedIntensity

        val blush = when (mood) {
            AvatarExpressions.ROMANTIC -> 0.75f
            AvatarExpressions.SHY -> 0.68f
            AvatarExpressions.HAPPY, AvatarExpressions.LAUGH, AvatarExpressions.PLAYFUL -> 0.44f
            AvatarExpressions.EMPATHETIC -> 0.30f
            else -> if (speaking) 0.16f else 0.10f
        }
        val glow = when {
            !backgroundFx -> 0.25f
            error -> 0.32f
            speaking -> 0.62f + 0.34f * amplitude
            listening -> 0.56f + 0.10f * abs(sin(t * 2.4)).toFloat()
            thinking -> 0.52f + 0.12f * abs(sin(t * 4.0)).toFloat()
            paused || input.mode == AssistantMode.OFF -> 0.28f
            else -> 0.42f
        }.coerceIn(0f, 1f)

        val statusLabel = when {
            paused -> "Paused"
            error -> "Error"
            speaking -> "Speaking • lip-sync"
            listening -> "Listening"
            thinking -> "Thinking"
            input.serviceActive -> "Ready"
            else -> "Idle"
        }

        return Avatar2DVisualState(
            mood = mood,
            mode = input.mode,
            speaking = speaking,
            listening = listening,
            thinking = thinking,
            paused = paused,
            error = error,
            mouthOpen = mouthOpen,
            eyeOpen = eyeOpen,
            headTiltDegrees = headTilt,
            headBob = headBob,
            bodySway = bodySway,
            hairSway = hairSway,
            blush = blush,
            glow = glow,
            browLift = browLift.coerceIn(-0.6f, 1.0f),
            smile = smile,
            statusLabel = statusLabel
        )
    }

    /** True when the current mood is one of the caring/playful expressions. */
    fun isAffectionate(mood: String): Boolean = sanitizeMood(mood) in ROMANTIC_MOODS
}

/**
 * Animated 2D female avatar rendered purely in Compose Canvas.
 * Uses one centralized [Avatar2DStateController] snapshot and draws in a
 * normalized unit space so it scales crisply on every screen size.
 */
@Composable
fun Animated2DAvatar(
    modifier: Modifier = Modifier,
    intensity: Float = 1f,
    voiceSync: Boolean = true,
    backgroundFx: Boolean = true,
    onClick: (() -> Unit)? = null
) {
    var clockMs by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            clockMs = SystemClock.uptimeMillis()
            delay(33L)
        }
    }
    val assistant = PoojaAssistantState
    val visual = remember(
        assistant.mode,
        assistant.expression,
        assistant.ttsActive,
        assistant.ttsAmplitude,
        assistant.ttsAmplitudeSeq,
        assistant.serviceActive,
        assistant.recognitionActive,
        assistant.isPaused,
        intensity,
        voiceSync,
        backgroundFx,
        clockMs
    ) {
        Avatar2DStateController.derive(
            input = Avatar2DInput(
                mode = assistant.mode,
                expression = assistant.expression,
                ttsActive = assistant.ttsActive,
                ttsAmplitude = assistant.ttsAmplitude,
                serviceActive = assistant.serviceActive,
                recognitionActive = assistant.recognitionActive,
                isPaused = assistant.isPaused
            ),
            intensity = intensity,
            voiceSync = voiceSync,
            backgroundFx = backgroundFx,
            clockMs = clockMs
        )
    }
    val description = "DREAM AI 2D avatar — ${visual.mood}, ${visual.statusLabel}"
    val baseModifier = modifier.semantics { contentDescription = description }
    val clickModifier = if (onClick != null) {
        baseModifier.clickable { onClick() }
    } else {
        baseModifier
    }
    Canvas(modifier = clickModifier) {
        drawAvatar2D(visual)
    }
}

private fun DrawScope.drawAvatar2D(v: Avatar2DVisualState) {
    val w = size.width
    val h = size.height
    val unit = minOf(w, h) / 100f
    val cx = w / 2f + v.bodySway * unit * 0.34f
    val cy = h / 2f + v.headBob * unit * 0.22f

    // Ambient premium glow halo behind the avatar.
    val glowRadius = 46f * unit * (1f + 0.035f * v.glow)
    val haloColor = when {
        v.error -> Color(0xFFE5484D)
        v.mood == AvatarExpressions.ROMANTIC || v.mood == AvatarExpressions.SHY -> Color(0xFFFF79B8)
        v.listening -> Color(0xFF2ED3B7)
        v.speaking -> Color(0xFF4C8DFF)
        else -> Color(0xFF5B8CFF)
    }
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                haloColor.copy(alpha = 0.24f + 0.18f * v.glow),
                haloColor.copy(alpha = 0.07f + 0.05f * v.glow),
                Color.Transparent
            ),
            center = Offset(cx, cy - 4f * unit),
            radius = glowRadius
        ),
        radius = glowRadius,
        center = Offset(cx, cy - 4f * unit)
    )

    // Breathing shoulders / torso with premium indigo-teal outfit.
    val torsoTop = cy + 24f * unit
    val torso = Path().apply {
        moveTo(cx - 34f * unit, cy + 49f * unit)
        cubicTo(
            cx - 32f * unit, torsoTop + 2f * unit,
            cx - 15f * unit, torsoTop - 2f * unit,
            cx, torsoTop - 2f * unit
        )
        cubicTo(
            cx + 15f * unit, torsoTop - 2f * unit,
            cx + 32f * unit, torsoTop + 2f * unit,
            cx + 34f * unit, cy + 49f * unit
        )
        close()
    }
    drawPath(
        path = torso,
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF6F8CFF), Color(0xFF3F55C9), Color(0xFF22307E)),
            startY = torsoTop,
            endY = cy + 49f * unit
        )
    )
    // Soft dupatta neckline.
    val neckline = Path().apply {
        moveTo(cx - 14f * unit, torsoTop + 2f * unit)
        cubicTo(
            cx - 6f * unit, torsoTop + 11f * unit,
            cx + 6f * unit, torsoTop + 11f * unit,
            cx + 14f * unit, torsoTop + 2f * unit
        )
    }
    drawPath(
        path = neckline,
        color = Color(0xFFFFD6E7).copy(alpha = 0.86f),
        style = Stroke(width = 2.4f * unit, cap = StrokeCap.Round)
    )
    // Tiny glowing pendant.
    drawCircle(Color(0xFFFFE3A3), radius = 1.9f * unit, center = Offset(cx, torsoTop + 8f * unit))

    // Neck.
    drawRoundRect(
        color = Color(0xFFE8A97E),
        topLeft = Offset(cx - 4.5f * unit, cy + 14f * unit),
        size = Size(9f * unit, 14f * unit),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f * unit, 4f * unit)
    )

    // Back hair (long flowing dark hair with a gentle sway).
    val hairSway = v.hairSway * unit * 0.34f
    val backHair = Path().apply {
        moveTo(cx - 26f * unit, cy - 10f * unit)
        cubicTo(
            cx - 33f * unit, cy + 8f * unit,
            cx - 31f * unit + hairSway * 0.4f, cy + 38f * unit,
            cx - 25f * unit + hairSway, cy + 55f * unit
        )
        cubicTo(
            cx - 14f * unit + hairSway, cy + 49f * unit,
            cx - 12f * unit, cy + 34f * unit,
            cx - 16f * unit, cy + 10f * unit
        )
        close()
    }
    drawPath(backHair, color = Color(0xFF1B1730))
    val backHairRight = Path().apply {
        moveTo(cx + 26f * unit, cy - 10f * unit)
        cubicTo(
            cx + 33f * unit, cy + 8f * unit,
            cx + 31f * unit + hairSway * 0.4f, cy + 38f * unit,
            cx + 25f * unit + hairSway, cy + 55f * unit
        )
        cubicTo(
            cx + 14f * unit + hairSway, cy + 49f * unit,
            cx + 12f * unit, cy + 34f * unit,
            cx + 16f * unit, cy + 10f * unit
        )
        close()
    }
    drawPath(backHairRight, color = Color(0xFF1B1730))

    // Head group rotated slightly by active state (tilt around neck pivot).
    rotate(degrees = v.headTiltDegrees, pivot = Offset(cx, cy + 16f * unit)) {
        // Ears.
        drawOval(
            color = Color(0xFFF1B48C),
            topLeft = Offset(cx - 26.5f * unit, cy - 3f * unit),
            size = Size(5.5f * unit, 10f * unit)
        )
        drawOval(
            color = Color(0xFFF1B48C),
            topLeft = Offset(cx + 21f * unit, cy - 3f * unit),
            size = Size(5.5f * unit, 10f * unit)
        )
        // Gold jhumka earrings.
        drawCircle(Color(0xFFFFD166), radius = 2.1f * unit, center = Offset(cx - 24f * unit, cy + 8f * unit))
        drawCircle(Color(0xFFFFD166), radius = 2.1f * unit, center = Offset(cx + 24f * unit, cy + 8f * unit))

        // Face.
        val faceTop = cy - 25f * unit
        val faceSize = Size(47f * unit, 56f * unit)
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFFFE1C8), Color(0xFFF7C39A), Color(0xFFE7A77C)),
                center = Offset(cx - 4f * unit, cy - 8f * unit),
                radius = 34f * unit
            ),
            topLeft = Offset(cx - 23.5f * unit, faceTop),
            size = faceSize
        )

        // Soft cheek blush.
        if (v.blush > 0.02f) {
            drawOval(
                color = Color(0xFFFF7E9C).copy(alpha = 0.30f * v.blush),
                topLeft = Offset(cx - 20f * unit, cy + 2f * unit),
                size = Size(12f * unit, 6.5f * unit)
            )
            drawOval(
                color = Color(0xFFFF7E9C).copy(alpha = 0.30f * v.blush),
                topLeft = Offset(cx + 8f * unit, cy + 2f * unit),
                size = Size(12f * unit, 6.5f * unit)
            )
        }

        // Front hair / side-swept fringe.
        val fringe = Path().apply {
            moveTo(cx - 25f * unit, cy - 8f * unit)
            cubicTo(
                cx - 23f * unit, cy - 32f * unit,
                cx + 23f * unit, cy - 32f * unit,
                cx + 25f * unit, cy - 8f * unit
            )
            cubicTo(
                cx + 15f * unit, cy - 19f * unit,
                cx + 3f * unit, cy - 24f * unit,
                cx - 3f * unit, cy - 25f * unit
            )
            cubicTo(
                cx - 10f * unit, cy - 20f * unit,
                cx - 19f * unit, cy - 15f * unit,
                cx - 25f * unit, cy - 8f * unit
            )
            close()
        }
        drawPath(
            fringe,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF27213F), Color(0xFF141122)),
                start = Offset(cx, cy - 31f * unit),
                end = Offset(cx, cy - 4f * unit)
            )
        )
        // Hair shine.
        drawArc(
            color = Color.White.copy(alpha = 0.16f),
            startAngle = 200f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(cx - 16f * unit, cy - 29f * unit),
            size = Size(32f * unit, 18f * unit),
            style = Stroke(width = 1.6f * unit, cap = StrokeCap.Round)
        )

        // Bindi.
        drawCircle(Color(0xFFD7263D), radius = 1.45f * unit, center = Offset(cx, cy - 13.5f * unit))

        // Eyebrows follow expression (lifted when listening/thinking, lowered when serious/error).
        val browY = cy - 9.5f * unit - v.browLift * 1.8f * unit
        val browTilt = when (v.mood) {
            AvatarExpressions.SERIOUS -> 1.4f
            AvatarExpressions.EMPATHETIC -> -1.2f
            AvatarExpressions.SHY, AvatarExpressions.ROMANTIC -> 0.9f
            AvatarExpressions.HAPPY, AvatarExpressions.LAUGH -> 0.6f
            else -> 0f
        }
        drawLine(
            color = Color(0xFF2A1F33),
            start = Offset(cx - 12.5f * unit, browY + browTilt * unit),
            end = Offset(cx - 4.2f * unit, browY - browTilt * unit),
            strokeWidth = 1.7f * unit,
            cap = StrokeCap.Round
        )
        drawLine(
            color = Color(0xFF2A1F33),
            start = Offset(cx + 4.2f * unit, browY - browTilt * unit),
            end = Offset(cx + 12.5f * unit, browY + browTilt * unit),
            strokeWidth = 1.7f * unit,
            cap = StrokeCap.Round
        )

        // Eyes (height responds to real blink + expression).
        val eyeOpen = v.eyeOpen.coerceIn(0.05f, 1f)
        drawEye(
            center = Offset(cx - 8.7f * unit, cy - 4.3f * unit),
            unit = unit,
            eyeOpen = eyeOpen,
            gazeX = if (v.listening) 0.8f else 0f
        )
        drawEye(
            center = Offset(cx + 8.7f * unit, cy - 4.3f * unit),
            unit = unit,
            eyeOpen = eyeOpen,
            gazeX = if (v.listening) 0.8f else 0f
        )

        // Subtle nose.
        val nose = Path().apply {
            moveTo(cx + 0.4f * unit, cy - 1f * unit)
            cubicTo(
                cx + 1.8f * unit, cy + 2f * unit,
                cx + 1.4f * unit, cy + 4.2f * unit,
                cx - 0.6f * unit, cy + 4.6f * unit
            )
        }
        drawPath(
            nose,
            color = Color(0xFFD18B63).copy(alpha = 0.75f),
            style = Stroke(width = 1.1f * unit, cap = StrokeCap.Round)
        )

        // Lips: closed smile or open lip-sync mouth driven by real TTS amplitude.
        val mouthCenter = Offset(cx, cy + 11f * unit)
        val mouthWidth = (12.5f + v.smile * 3.2f) * unit
        val open = v.mouthOpen
        if (open > 0.06f) {
            val mouthHeight = (2.6f + open * 7.8f) * unit
            // Inner mouth.
            drawOval(
                color = Color(0xFF5B1729),
                topLeft = Offset(mouthCenter.x - mouthWidth * 0.42f, mouthCenter.y - mouthHeight * 0.35f),
                size = Size(mouthWidth * 0.84f, mouthHeight)
            )
            // Teeth hint.
            drawRoundRect(
                color = Color(0xFFFFF7EE),
                topLeft = Offset(mouthCenter.x - mouthWidth * 0.30f, mouthCenter.y - mouthHeight * 0.35f),
                size = Size(mouthWidth * 0.60f, (mouthHeight * 0.30f).coerceAtLeast(0.7f * unit)),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1f * unit, 1f * unit)
            )
            // Lower lip.
            drawOval(
                color = Color(0xFFD94F6E),
                topLeft = Offset(mouthCenter.x - mouthWidth * 0.38f, mouthCenter.y + mouthHeight * 0.20f),
                size = Size(mouthWidth * 0.76f, mouthHeight * 0.32f)
            )
        } else {
            // Closed smiling lips.
            val upper = Path().apply {
                moveTo(mouthCenter.x - mouthWidth * 0.5f, mouthCenter.y)
                cubicTo(
                    mouthCenter.x - mouthWidth * 0.28f, mouthCenter.y - (2.2f + v.smile * 1.4f) * unit,
                    mouthCenter.x - mouthWidth * 0.10f, mouthCenter.y - 1.5f * unit,
                    mouthCenter.x, mouthCenter.y - (1.0f + v.smile * 0.4f) * unit
                )
                cubicTo(
                    mouthCenter.x + mouthWidth * 0.10f, mouthCenter.y - 1.5f * unit,
                    mouthCenter.x + mouthWidth * 0.28f, mouthCenter.y - (2.2f + v.smile * 1.4f) * unit,
                    mouthCenter.x + mouthWidth * 0.5f, mouthCenter.y
                )
                cubicTo(
                    mouthCenter.x + mouthWidth * 0.22f, mouthCenter.y + (1.1f + v.smile * 0.7f) * unit,
                    mouthCenter.x - mouthWidth * 0.22f, mouthCenter.y + (1.1f + v.smile * 0.7f) * unit,
                    mouthCenter.x - mouthWidth * 0.5f, mouthCenter.y
                )
                close()
            }
            drawPath(upper, color = Color(0xFFD94F6E))
            drawPath(
                Path().apply {
                    moveTo(mouthCenter.x - mouthWidth * 0.30f, mouthCenter.y + (1.0f + v.smile * 0.4f) * unit)
                    cubicTo(
                        mouthCenter.x - mouthWidth * 0.1f, mouthCenter.y + (2.2f + v.smile * 0.8f) * unit,
                        mouthCenter.x + mouthWidth * 0.1f, mouthCenter.y + (2.2f + v.smile * 0.8f) * unit,
                        mouthCenter.x + mouthWidth * 0.30f, mouthCenter.y + (1.0f + v.smile * 0.4f) * unit
                    )
                },
                color = Color(0xFFFF9DB5).copy(alpha = 0.75f),
                style = Stroke(width = 1.2f * unit, cap = StrokeCap.Round)
            )
        }

        // Tiny forehead highlight / premium sheen.
        drawOval(
            color = Color.White.copy(alpha = 0.14f),
            topLeft = Offset(cx - 14f * unit, cy - 20f * unit),
            size = Size(16f * unit, 7f * unit)
        )
    }

    // Listening/speaking energy rings around the head (only while actually active).
    if (v.listening || v.speaking || v.thinking) {
        val ringColor = when {
            v.speaking -> Color(0xFF75A7FF)
            v.listening -> Color(0xFF58E2C2)
            else -> Color(0xFFB69CFF)
        }
        val pulse = 0.6f + 0.4f * abs(sin((v.glow + v.mouthOpen) * 3.0)).toFloat()
        drawCircle(
            color = ringColor.copy(alpha = 0.22f + 0.18f * pulse),
            radius = 35f * unit + 3f * unit * pulse,
            center = Offset(cx, cy - 1f * unit),
            style = Stroke(width = 1.3f * unit)
        )
    }
}

private fun DrawScope.drawEye(
    center: Offset,
    unit: Float,
    eyeOpen: Float,
    gazeX: Float
) {
    val halfW = 5.4f * unit
    val halfH = 4.1f * unit * eyeOpen
    if (eyeOpen < 0.13f) {
        drawLine(
            color = Color(0xFF2A1F33),
            start = Offset(center.x - halfW, center.y),
            end = Offset(center.x + halfW, center.y),
            strokeWidth = 1.5f * unit,
            cap = StrokeCap.Round
        )
        return
    }
    drawOval(
        color = Color(0xFFFFF9F2),
        topLeft = Offset(center.x - halfW, center.y - halfH),
        size = Size(halfW * 2f, halfH * 2f)
    )
    val irisR = minOf(halfW * 0.62f, halfH * 0.88f)
    val irisCenter = Offset(center.x + gazeX * unit * 0.9f, center.y)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFF8A5A2E), Color(0xFF4B2A16), Color(0xFF20120B)),
            center = irisCenter,
            radius = irisR
        ),
        radius = irisR,
        center = irisCenter
    )
    drawCircle(Color(0xFF120A06), radius = irisR * 0.48f, center = irisCenter)
    drawCircle(Color.White.copy(alpha = 0.9f), radius = irisR * 0.24f, center = Offset(irisCenter.x - irisR * 0.32f, irisCenter.y - irisR * 0.35f))
    // Upper lash line.
    drawArc(
        color = Color(0xFF2A1F33),
        startAngle = 188f,
        sweepAngle = 164f,
        useCenter = false,
        topLeft = Offset(center.x - halfW, center.y - halfH),
        size = Size(halfW * 2f, halfH * 2f),
        style = Stroke(width = 1.5f * unit, cap = StrokeCap.Round)
    )
}
