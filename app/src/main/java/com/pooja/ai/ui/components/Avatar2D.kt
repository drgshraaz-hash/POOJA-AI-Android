package com.pooja.ai.ui.components

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pooja.ai.assistant.AssistantMode
import com.pooja.ai.assistant.AvatarExpressions
import com.pooja.ai.assistant.PoojaAssistantState
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Inputs to the single centralized 2D avatar state controller (pure/testable). */
data class Avatar2DInput(
    val mode: AssistantMode = AssistantMode.OFF,
    val expression: String = AvatarExpressions.NEUTRAL,
    val ttsActive: Boolean = false,
    val ttsAmplitude: Float = 0f,
    val serviceActive: Boolean = false,
    val recognitionActive: Boolean = false,
    val isPaused: Boolean = false,
    val ttsText: String = "",
    val ttsRangeStart: Int = 0,
    val ttsRangeEnd: Int = 0,
    val ttsAudioMode: String = "idle",
    val ttsRate: Float = 1f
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
    val statusLabel: String,
    // ---- Layered-avatar extensions (new ultra-premium 2D rig) ----
    val sleeping: Boolean = false,
    val breath: Float = 0f,
    val browTilt: Float = 0f,
    val gazeX: Float = 0f,
    val gazeY: Float = 0f,
    val eyeShape: String = "open",
    val mouthViseme: String = "rest",
    val mouthExpression: String = "mouth_neutral"
)

/**
 * Centralized state controller for the animated layered 2D female avatar.
 * All visuals (breathing, natural blink/double-blink, gaze, head tilt,
 * expressions, brows, viseme/lip-sync, blush, glow) derive from real
 * assistant/TTS state and a deterministic animation clock — never from
 * random or fabricated speech flags.
 */
object Avatar2DStateController {

    private val ROMANTIC_MOODS = setOf(
        AvatarExpressions.SHY,
        AvatarExpressions.ROMANTIC,
        AvatarExpressions.PLAYFUL
    )

    /** Extended expression aliases required by the layered 2D rig. Legacy AvatarExpressions.ALL stays 9 items. */
    private val EXTENDED_MOODS = setOf(
        "friendly", "listening", "thinking", "speaking", "laughing",
        "surprised", "concerned", "sad", "caring"
    )
    val SUPPORTED_MOODS: Set<String> = AvatarExpressions.ALL + EXTENDED_MOODS

    val SUPPORTED_EYE_SHAPES: Set<String> = setOf(
        "open", "open_left", "open_right", "open_up", "open_down", "half", "closed", "smile", "wide"
    )

    val SUPPORTED_VISEMES: Set<String> = setOf("rest", "aa", "ee", "oo", "mm", "fv", "ss", "nn")

    private const val BLINK_CYCLE_MS = 4800L

    fun sanitizeMood(raw: String?): String {
        val normalized = raw?.trim()?.lowercase() ?: return AvatarExpressions.NEUTRAL
        return if (normalized in SUPPORTED_MOODS) normalized else AvatarExpressions.NEUTRAL
    }

    /** Deterministic natural blink envelope: 0 = open, 1 = fully closed. */
    fun blinkCoverage(clockMs: Long): Float {
        val safe = clockMs.coerceAtLeast(0L)
        val cycle = safe / BLINK_CYCLE_MS
        val within = safe % BLINK_CYCLE_MS
        // Vary blink timing per cycle so it never looks metronomic.
        val offset = ((cycle * 37L + 23L) % 850L) + 150L
        val first = blinkPulse(within - offset)
        if (first > 0f) return first
        // Occasional double blink every 4th cycle.
        if (cycle % 4L == 2L) {
            val second = blinkPulse(within - offset - 250L)
            if (second > 0f) return second
        }
        return 0f
    }

    private fun blinkPulse(ms: Long): Float {
        if (ms < 0L || ms > 165L) return 0f
        return when {
            ms < 62L -> (ms / 62f).coerceIn(0f, 1f)
            ms < 90L -> 1f
            else -> (1f - (ms - 90L) / 75f).coerceIn(0f, 1f)
        }
    }

    /** Maps a real TTS character (Hindi or English) to a viseme shape. */
    fun visemeForChar(rawChar: Char): String? {
        val ch = rawChar.lowercaseChar()
        if (ch.isWhitespace() || ch in ".,!?;:\"'“”‘’()[]{}—–-…।॥") return null
        return when (ch) {
            'अ', 'आ', 'ा', 'a' -> "aa"
            'इ', 'ई', 'ि', 'ी', 'i', 'e', 'y' -> "ee"
            'उ', 'ऊ', 'ु', 'ू', 'ए', 'ै', 'ओ', 'ो', 'औ', 'ौ', 'u', 'o' -> "oo"
            'फ', 'f', 'v', 'w' -> "fv"
            'म', 'प', 'ब', 'भ', 'm', 'p', 'b' -> "mm"
            'स', 'श', 'ष', 'ज', 'झ', 'च', 'छ', 'z', 's', 'c', 'j', 'x' -> "ss"
            'त', 'थ', 'द', 'ध', 'न', 'ट', 'ठ', 'ड', 'ढ', 'ण', 'ल', 'र', 'क', 'ख', 'ग', 'घ', 'ह', 'य',
            't', 'd', 'n', 'l', 'r', 'k', 'g', 'h' -> "nn"
            else -> null
        }
    }

    private fun visemeFromTextRange(input: Avatar2DInput): String? {
        val text = input.ttsText
        if (text.isEmpty()) return null
        val start = input.ttsRangeStart.coerceIn(0, text.length - 1)
        val end = input.ttsRangeEnd.coerceIn(start + 1, text.length)
        // Scan the reported word range for the strongest mouth shape.
        for (i in start until end) {
            val ch = text[i]
            if (ch.isWhitespace()) continue
            val mapped = visemeForChar(ch)
            if (mapped != null) return mapped
        }
        return null
    }

    private fun fallbackViseme(amplitude: Float, clockMs: Long, rate: Float, rangeStart: Int): String {
        val high = listOf("aa", "ee", "oo", "aa", "fv", "nn")
        val mid = listOf("nn", "ee", "fv", "aa", "ss")
        val low = listOf("mm", "ss", "nn")
        val seq = when {
            amplitude > 0.52f -> high
            amplitude > 0.20f -> mid
            else -> low
        }
        val interval = (118.0 / rate.coerceIn(0.5f, 2.0f)).coerceAtLeast(55.0)
        val step = floor(clockMs / interval).toLong() + (rangeStart / 2).toLong()
        val idx = ((step % seq.size) + seq.size) % seq.size
        return seq[idx.toInt()]
    }

    fun mouthExpressionForMood(mood: String): String = when (mood) {
        "laugh", "laughing" -> "mouth_laugh"
        "surprised" -> "mouth_surprised"
        "concerned" -> "mouth_concerned"
        "sad" -> "mouth_sad"
        "caring" -> "mouth_caring"
        "romantic", AvatarExpressions.SHY -> "mouth_romantic"
        "happy", "friendly", AvatarExpressions.PLAYFUL, "listening" -> "mouth_smile"
        AvatarExpressions.EMPATHETIC -> "mouth_caring"
        AvatarExpressions.ATTENTIVE -> "mouth_smile"
        else -> "mouth_neutral"
    }

    private fun gazeLayerFor(mood: String, listening: Boolean, thinking: Boolean, clockMs: Long): String {
        if (thinking) {
            val phase = ((clockMs / 1500L) + ((clockMs / 6000L) * 2L)) % 3L
            return when (phase) {
                0L -> "open_up"
                1L -> "open_right"
                else -> "open_left"
            }
        }
        if (listening) return "open" // attentive eye contact toward the user
        return when (mood) {
            AvatarExpressions.SHY, "sad" -> "open_down"
            "concerned" -> "open"
            else -> {
                // Subtle idle saccade once per cycle, never constant eye darting.
                val cycle = clockMs / 4300L
                val within = clockMs % 4300L
                if (within in 2350L..2980L) {
                    if (cycle % 2L == 0L) "open_right" else "open_left"
                } else {
                    "open"
                }
            }
        }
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

        val paused = input.isPaused
        val sleeping = paused
        val listening = !paused && input.mode == AssistantMode.LISTENING && input.recognitionActive
        val thinking = !paused && (input.mode == AssistantMode.UNDERSTANDING || input.mode == AssistantMode.THINKING)
        val error = input.mode == AssistantMode.ERROR
        val speaking = !paused && input.ttsActive

        val baseMood = sanitizeMood(input.expression)
        val mood = when {
            error -> AvatarExpressions.SERIOUS
            paused || input.mode == AssistantMode.OFF -> AvatarExpressions.NEUTRAL
            listening -> if (baseMood == AvatarExpressions.NEUTRAL) AvatarExpressions.ATTENTIVE else baseMood
            else -> baseMood
        }

        // Natural blink / double-blink envelope, deterministic and bounded.
        val blink = if (sleeping) 1f else blinkCoverage(clockMs)

        val amplitude = input.ttsAmplitude.coerceIn(0f, 1f)
        val rate = input.ttsRate.coerceIn(0.5f, 2.0f)
        val pcmMode = input.ttsAudioMode != "tts-text-fallback"
        val carrierFallback = speaking && voiceSync && !pcmMode
        val carrierSynthetic = speaking && (!voiceSync || carrierFallback)
        val speechCarrier = when {
            !speaking -> 0f
            voiceSync && pcmMode -> amplitude
            else -> 0.22f + 0.22f * abs(sin(t * 7.0 * rate)).toFloat()
        }
        val syllable = if (speaking) 0.76f + 0.24f * abs(sin(t * 11.5 * rate + 0.6)).toFloat() else 0f
        // Lip-sync is driven by real PCM RMS amplitude when available. Only when
        // the TTS engine has no PCM path (or user disabled voice sync) does it use
        // a speech-gated syllable carrier while real TTS playback is active.
        val mouthOpen = if (speaking) {
            (speechCarrier * 1.05f * syllable).coerceIn(0f, 1f)
        } else 0f

        val visemeAmplitude = when {
            !speaking -> 0f
            voiceSync && pcmMode -> amplitude
            carrierSynthetic -> (0.22f + 0.24f * abs(sin(t * 8.5 * rate + 0.4)).toFloat()) * syllable
            else -> 0f
        }
        val mouthViseme = when {
            !speaking || visemeAmplitude < 0.035f -> "rest"
            else -> visemeFromTextRange(input)
                ?: fallbackViseme(visemeAmplitude, clockMs, rate, input.ttsRangeStart)
        }

        val mouthExpression = mouthExpressionForMood(mood)

        val smile = when (mood) {
            AvatarExpressions.HAPPY, AvatarExpressions.LAUGH, AvatarExpressions.PLAYFUL, "laughing" -> 0.92f
            "friendly" -> 0.82f
            AvatarExpressions.ROMANTIC, AvatarExpressions.SHY -> 0.72f
            "caring" -> 0.66f
            AvatarExpressions.EMPATHETIC -> 0.52f
            "concerned", "sad" -> 0.20f
            "surprised" -> 0.24f
            AvatarExpressions.ATTENTIVE, "listening" -> 0.42f
            AvatarExpressions.SERIOUS -> 0.14f
            else -> 0.36f
        }
        val browLift = when {
            "surprised" == mood -> 0.95f
            thinking -> 0.70f
            listening -> 0.55f
            mood == AvatarExpressions.HAPPY || mood == AvatarExpressions.LAUGH || mood == "laughing" || mood == "friendly" -> 0.50f
            mood == "sad" || mood == "concerned" || mood == AvatarExpressions.EMPATHETIC || mood == "caring" -> 0.38f
            error -> -0.35f
            mood == AvatarExpressions.SERIOUS -> -0.20f
            else -> 0.18f
        } + if (speaking) 0.14f * amplitude else 0f

        // Positive = worried/concerned (inner corners up); negative = serious (inner corners down).
        val browTilt = when {
            error || mood == AvatarExpressions.SERIOUS -> -5.5f
            mood == "sad" -> 7.0f
            mood == "concerned" || mood == AvatarExpressions.EMPATHETIC || mood == "caring" -> 5.0f
            mood == AvatarExpressions.SHY || mood == AvatarExpressions.ROMANTIC -> 1.8f
            mood == "surprised" -> 0f
            else -> 0f
        }

        val breath = sin(t * 1.7).toFloat()
        val sway = sin(t * 0.85).toFloat()
        val headNod = if (speaking) sin(t * 5.2).toFloat() * 0.18f * amplitude else 0f
        val tiltDirection = when {
            sleeping -> 0f
            mood == AvatarExpressions.SHY || mood == AvatarExpressions.ROMANTIC -> -1f
            listening -> 1f
            mood == "sad" -> -0.8f
            thinking -> -0.5f
            mood == "caring" -> 0.7f
            else -> 0f
        }
        val activeScale = if (sleeping) 0.35f else 1f
        val headTilt = (sway * 2.4f * activeScale + headNod * 3.2f + tiltDirection * 2.8f +
            if (thinking) -3.2f else 0f) * clampedIntensity
        val headBob = (breath * 2.6f * activeScale + headNod * 3.6f) * clampedIntensity
        val bodySway = (sway * 2.0f * activeScale) * clampedIntensity
        val hairSway = (sin(t * 1.25 + 0.4).toFloat() * 3.6f * activeScale + sway * 1.4f * activeScale) * clampedIntensity

        val blush = when (mood) {
            AvatarExpressions.ROMANTIC -> 0.75f
            AvatarExpressions.SHY -> 0.68f
            AvatarExpressions.HAPPY, AvatarExpressions.LAUGH, AvatarExpressions.PLAYFUL, "laughing" -> 0.44f
            "friendly", "caring" -> 0.36f
            AvatarExpressions.EMPATHETIC -> 0.30f
            else -> if (speaking) 0.16f else 0.10f
        }
        val glow = when {
            !backgroundFx -> 0.25f
            error -> 0.32f
            sleeping -> 0.20f
            speaking -> 0.62f + 0.34f * amplitude
            listening -> 0.56f + 0.10f * abs(sin(t * 2.4)).toFloat()
            thinking -> 0.52f + 0.12f * abs(sin(t * 4.0)).toFloat()
            paused || input.mode == AssistantMode.OFF -> 0.28f
            else -> 0.42f
        }.coerceIn(0f, 1f)

        val baseOpen = when {
            mood == AvatarExpressions.SHY || mood == AvatarExpressions.ROMANTIC -> 0.86f
            else -> 0.92f
        }
        val eyeOpen = if (sleeping) 0f else (baseOpen * (1f - blink)).coerceIn(0f, 1f)

        val baseEyeShape = when (mood) {
            "laugh", "laughing" -> "smile"
            "surprised" -> "wide"
            else -> "open"
        }
        val eyeShape = when {
            sleeping -> "closed"
            baseEyeShape == "smile" -> "smile"
            blink >= 0.70f -> "closed"
            blink >= 0.14f -> "half"
            baseEyeShape != "open" -> baseEyeShape
            else -> gazeLayerFor(mood, listening, thinking, clockMs)
        }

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
            statusLabel = statusLabel,
            sleeping = sleeping,
            breath = breath * activeScale,
            browTilt = browTilt.coerceIn(-8f, 8f),
            gazeX = when (eyeShape) {
                "open_left" -> -1f
                "open_right" -> 1f
                "open_down" -> -0.2f
                else -> 0f
            },
            gazeY = when (eyeShape) {
                "open_up" -> -1f
                "open_down" -> 1f
                else -> 0f
            },
            eyeShape = eyeShape,
            mouthViseme = mouthViseme,
            mouthExpression = mouthExpression
        )
    }

    /** True when the current mood is one of the caring/playful expressions. */
    fun isAffectionate(mood: String): Boolean = sanitizeMood(mood) in ROMANTIC_MOODS
}

/**
 * Active ultra-premium layered 2D female avatar.
 *
 * Uses one centralized [Avatar2DStateController] target snapshot and a single
 * [withFrameNanos] animation loop (pause/resume aware) to draw independent
 * illustration layers (hair, body, outfit, dupatta, head, eyes, brows, mouth,
 * earrings) from `assets/avatar2d/`. If layers cannot be loaded, it falls back
 * gracefully to the built-in vector renderer so the avatar never disappears.
 */
@Composable
fun Animated2DAvatar(
    modifier: Modifier = Modifier,
    intensity: Float = 1f,
    voiceSync: Boolean = true,
    backgroundFx: Boolean = true,
    onClick: (() -> Unit)? = null
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val layerLoad by rememberAvatarLayerSet()
    val animator = remember { AvatarFrameAnimator() }
    var frame by remember { mutableStateOf<AvatarRenderFrame?>(null) }

    val intensityState = rememberUpdatedState(intensity)
    val voiceSyncState = rememberUpdatedState(voiceSync)
    val backgroundFxState = rememberUpdatedState(backgroundFx)
    val resumedState = rememberUpdatedState(resumed)

    LaunchedEffect(Unit) {
        var animClockMs = 0L
        var lastRenderNanos = 0L
        while (isActive) {
            withFrameNanos { frameNanos ->
                if (!resumedState.value) {
                    lastRenderNanos = 0L
                    return@withFrameNanos
                }
                val previous = lastRenderNanos
                if (previous != 0L && frameNanos - previous < 14_000_000L) {
                    return@withFrameNanos
                }
                lastRenderNanos = frameNanos
                val dtMs = if (previous == 0L) 16f else ((frameNanos - previous) / 1_000_000f).coerceIn(4f, 60f)
                animClockMs += dtMs.toLong()

                val assistant = PoojaAssistantState
                val visual = Avatar2DStateController.derive(
                    input = Avatar2DInput(
                        mode = assistant.mode,
                        expression = assistant.expression,
                        ttsActive = assistant.ttsActive,
                        ttsAmplitude = assistant.ttsAmplitude,
                        serviceActive = assistant.serviceActive,
                        recognitionActive = assistant.recognitionActive,
                        isPaused = assistant.isPaused,
                        ttsText = assistant.ttsText,
                        ttsRangeStart = assistant.ttsRangeStart,
                        ttsRangeEnd = assistant.ttsRangeEnd,
                        ttsAudioMode = assistant.ttsAudioMode,
                        ttsRate = assistant.ttsRate
                    ),
                    intensity = intensityState.value,
                    voiceSync = voiceSyncState.value,
                    backgroundFx = backgroundFxState.value,
                    clockMs = animClockMs
                )
                frame = animator.update(visual, dtMs)
            }
        }
    }

    val assistantNow = PoojaAssistantState
    val description = "DREAM AI 2D avatar — ${assistantNow.expression}, ${assistantNow.mode.name.lowercase()}"
    val baseModifier = modifier.semantics { contentDescription = description }
    val clickModifier = if (onClick != null) {
        baseModifier.clickable { onClick() }
    } else {
        baseModifier
    }
    val load = layerLoad
    Box(modifier = clickModifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val current = frame
            val layers = load.layers
            if (current != null && layers != null) {
                drawLayeredAvatar(current, layers)
            } else if (current != null && load.error != null) {
                // Graceful fallback: built-in vector avatar if assets fail to load.
                drawAvatar2D(current.visual)
            } else if (current != null) {
                // Tiny loading halo while PNG parts decode (usually < 100 ms).
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x333F8CFF), Color.Transparent),
                        center = Offset(size.width / 2f, size.height * 0.45f),
                        radius = minOf(size.width, size.height) * 0.42f
                    ),
                    radius = minOf(size.width, size.height) * 0.42f,
                    center = Offset(size.width / 2f, size.height * 0.45f)
                )
            }
        }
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
