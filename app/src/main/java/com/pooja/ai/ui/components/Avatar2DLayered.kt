package com.pooja.ai.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private const val TAG = "DreamAvatar2D"

/** Metadata for one pre-rendered illustration part, in 1024x1280 design coordinates. */
internal data class AvatarLayerMeta(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float
)

internal data class AvatarLayer(
    val image: ImageBitmap,
    val meta: AvatarLayerMeta
)

/** Complete layered 2D rig loaded from assets/avatar2d (manifest + PNG parts). */
internal class AvatarLayerSet(
    val canvasWidth: Float,
    val canvasHeight: Float,
    val layers: Map<String, AvatarLayer>
) {
    fun layer(name: String): AvatarLayer? = layers[name]
}

internal data class AvatarLayerLoad(
    val layers: AvatarLayerSet? = null,
    val error: String? = null
)

/**
 * Loads all illustration layers off the main thread. A missing/corrupt asset
 * never crashes the app: [AvatarLayerLoad.error] is reported and the Compose
 * host falls back to the built-in vector renderer.
 */
@Composable
internal fun rememberAvatarLayerSet(): State<AvatarLayerLoad> {
    val context = LocalContext.current
    return produceState(initialValue = AvatarLayerLoad(), context) {
        value = withContext(Dispatchers.IO) {
            loadAvatarLayers(context)
        }
    }
}

private fun loadAvatarLayers(context: Context): AvatarLayerLoad {
    return try {
        val manifestText = context.assets.open("avatar2d/manifest.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val root = JSONObject(manifestText)
        val canvas = root.getJSONObject("canvas")
        val canvasW = canvas.optDouble("width", 1024.0).toFloat()
        val canvasH = canvas.optDouble("height", 1280.0).toFloat()
        val layersObj = root.getJSONObject("layers")
        val loaded = LinkedHashMap<String, AvatarLayer>()
        val keys = layersObj.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            val metaObj = layersObj.getJSONObject(name)
            val meta = AvatarLayerMeta(
                x = metaObj.optDouble("x", 0.0).toFloat(),
                y = metaObj.optDouble("y", 0.0).toFloat(),
                w = metaObj.optDouble("w", 1.0).toFloat(),
                h = metaObj.optDouble("h", 1.0).toFloat()
            )
            val bitmap = context.assets.open("avatar2d/$name.png").use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: throw IllegalStateException("decode failed: $name")
            loaded[name] = AvatarLayer(bitmap.asImageBitmap(), meta)
        }
        val required = listOf(
            "hair_back", "body_skin", "outfit", "dupatta", "head", "hair_front", "earrings",
            "brow_left", "brow_right", "eyes_open", "eyes_half", "eyes_closed", "eyes_smile", "eyes_wide",
            "eyes_open_left", "eyes_open_right", "eyes_open_up", "eyes_open_down",
            "mouth_neutral", "mouth_smile", "mouth_laugh", "mouth_surprised", "mouth_concerned",
            "mouth_sad", "mouth_caring", "mouth_romantic", "mouth_rest",
            "mouth_aa", "mouth_ee", "mouth_oo", "mouth_fv", "mouth_ss", "mouth_nn", "mouth_mm"
        )
        val missing = required.filter { it !in loaded }
        if (missing.isNotEmpty()) {
            throw IllegalStateException("missing avatar layers: ${missing.joinToString()}")
        }
        Log.i(TAG, "Loaded ${loaded.size} layered avatar parts (${canvasW.toInt()}x${canvasH.toInt()} design)")
        AvatarLayerLoad(AvatarLayerSet(canvasW, canvasH, loaded))
    } catch (t: Throwable) {
        Log.e(TAG, "Avatar layer load failed: ${t.javaClass.simpleName}: ${t.message}")
        AvatarLayerLoad(error = "${t.javaClass.simpleName}: ${t.message ?: "asset error"}")
    }
}

/** Smoothed render snapshot produced by [AvatarFrameAnimator] from the central state. */
internal data class AvatarRenderFrame(
    val visual: Avatar2DVisualState,
    val headTiltDegrees: Float,
    val headBob: Float,
    val bodySway: Float,
    val hairSway: Float,
    val breath: Float,
    val blush: Float,
    val glow: Float,
    val browLift: Float,
    val browTilt: Float,
    val mouthOpen: Float,
    val eyeFrom: String,
    val eyeTo: String,
    val eyeBlend: Float,
    val visemeFrom: String,
    val visemeTo: String,
    val visemeBlend: Float,
    val mouthFrom: String,
    val mouthTo: String,
    val mouthBlend: Float
)

/**
 * Interpolates every animated parameter and crossfades discrete eye/mouth
 * parts. The controller stays the single source of truth; this class only
 * removes hard jumps between frames/expressions for smooth 2D animation.
 */
internal class AvatarFrameAnimator {
    private var initialised = false
    private var headTilt = 0f
    private var headBob = 0f
    private var bodySway = 0f
    private var hairSway = 0f
    private var breath = 0f
    private var blush = 0f
    private var glow = 0f
    private var browLift = 0f
    private var browTilt = 0f
    private var mouthOpen = 0f

    private var eyeFrom = "open"
    private var eyeTo = "open"
    private var eyeBlend = 1f
    private var visemeFrom = "rest"
    private var visemeTo = "rest"
    private var visemeBlend = 1f
    private var mouthFrom = "mouth_neutral"
    private var mouthTo = "mouth_neutral"
    private var mouthBlend = 1f

    fun reset() {
        initialised = false
    }

    fun update(visual: Avatar2DVisualState, dtMs: Float): AvatarRenderFrame {
        val dt = dtMs.coerceIn(0.5f, 60f) / 1000f
        fun smooth(current: Float, target: Float, tauSeconds: Float): Float {
            if (!initialised) return target
            val k = 1f - exp((-dt / tauSeconds).toDouble()).toFloat()
            return current + (target - current) * k
        }
        val newHeadTilt = smooth(headTilt, visual.headTiltDegrees, 0.12f)
        val newHeadBob = smooth(headBob, visual.headBob, 0.14f)
        val newBodySway = smooth(bodySway, visual.bodySway, 0.16f)
        val newHairSway = smooth(hairSway, visual.hairSway, 0.20f)
        val newBreath = smooth(breath, visual.breath, 0.30f)
        val newBlush = smooth(blush, visual.blush, 0.25f)
        val newGlow = smooth(glow, visual.glow, 0.25f)
        val newBrowLift = smooth(browLift, visual.browLift, 0.12f)
        val newBrowTilt = smooth(browTilt, visual.browTilt, 0.16f)
        val newMouthOpen = smooth(mouthOpen, visual.mouthOpen, 0.05f)

        if (!initialised) {
            eyeFrom = visual.eyeShape
            eyeTo = visual.eyeShape
            eyeBlend = 1f
            visemeFrom = visual.mouthViseme
            visemeTo = visual.mouthViseme
            visemeBlend = 1f
            mouthFrom = visual.mouthExpression
            mouthTo = visual.mouthExpression
            mouthBlend = 1f
            initialised = true
        } else {
            // Eye layer crossfade (fast enough for natural blinks).
            if (visual.eyeShape != eyeTo) {
                eyeFrom = eyeTo
                eyeTo = visual.eyeShape
                eyeBlend = 0f
            }
            eyeBlend = (eyeBlend + dtMs / 75f).coerceAtMost(1f)

            // Viseme crossfade while speaking.
            if (visual.mouthViseme != visemeTo) {
                visemeFrom = visemeTo
                visemeTo = visual.mouthViseme
                visemeBlend = 0f
            }
            visemeBlend = (visemeBlend + dtMs / 85f).coerceAtMost(1f)

            // Expression mouth crossfade.
            if (visual.mouthExpression != mouthTo) {
                mouthFrom = mouthTo
                mouthTo = visual.mouthExpression
                mouthBlend = 0f
            }
            mouthBlend = (mouthBlend + dtMs / 200f).coerceAtMost(1f)
        }

        headTilt = newHeadTilt
        headBob = newHeadBob
        bodySway = newBodySway
        hairSway = newHairSway
        breath = newBreath
        blush = newBlush
        glow = newGlow
        browLift = newBrowLift
        browTilt = newBrowTilt
        mouthOpen = newMouthOpen

        return AvatarRenderFrame(
            visual = visual,
            headTiltDegrees = headTilt,
            headBob = headBob,
            bodySway = bodySway,
            hairSway = hairSway,
            breath = breath,
            blush = blush,
            glow = glow,
            browLift = browLift,
            browTilt = browTilt,
            mouthOpen = mouthOpen,
            eyeFrom = eyeFrom,
            eyeTo = eyeTo,
            eyeBlend = eyeBlend,
            visemeFrom = visemeFrom,
            visemeTo = visemeTo,
            visemeBlend = visemeBlend,
            mouthFrom = mouthFrom,
            mouthTo = mouthTo,
            mouthBlend = mouthBlend
        )
    }
}

private fun Color.lerpColor(other: Color, t: Float): Color {
    val k = t.coerceIn(0f, 1f)
    return Color(
        red = red + (other.red - red) * k,
        green = green + (other.green - green) * k,
        blue = blue + (other.blue - blue) * k,
        alpha = alpha + (other.alpha - alpha) * k
    )
}

/** Renders the layered illustration with independent transforms for every body part. */
internal fun DrawScope.drawLayeredAvatar(frame: AvatarRenderFrame, rig: AvatarLayerSet) {
    val v = frame.visual
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) return
    val scale = min(w / rig.canvasWidth, h / rig.canvasHeight)
    // Anchor at bottom-centre so the character always fills the stage with a
    // consistent 4:5 aspect ratio (never stretched, never cropped sideways).
    val originX = (w - rig.canvasWidth * scale) / 2f
    val originY = h - rig.canvasHeight * scale

    fun dx(x: Float): Float = originX + x * scale
    fun dy(y: Float): Float = originY + y * scale

    fun DrawScope.drawPart(name: String, alpha: Float = 1f, filter: FilterQuality = FilterQuality.Low) {
        if (alpha <= 0.004f) return
        val layer = rig.layer(name) ?: return
        val m = layer.meta
        val left = dx(m.x).roundToInt()
        val top = dy(m.y).roundToInt()
        val width = (m.w * scale).roundToInt().coerceAtLeast(1)
        val height = (m.h * scale).roundToInt().coerceAtLeast(1)
        drawImage(
            image = layer.image,
            dstOffset = IntOffset(left, top),
            dstSize = IntSize(width, height),
            alpha = alpha.coerceIn(0f, 1f),
            filterQuality = filter
        )
    }

    // ---- Ambient light halo (transparent background, no rectangular panel) ----
    val glow = frame.glow.coerceIn(0f, 1f)
    if (glow > 0.01f) {
        val haloCenter = Offset(dx(512f), dy(560f))
        val haloColor = when {
            v.error -> Color(0xFFF06A73)
            v.mood == "romantic" || v.mood == AvatarExpressionsShy -> Color(0xFFFF8EBB)
            v.listening -> Color(0xFF47DCC5)
            v.mood == "laugh" || v.mood == "happy" || v.mood == "playful" || v.mood == "friendly" -> Color(0xFF8EC5FF)
            v.thinking -> Color(0xFFB39DFF)
            else -> Color(0xFF63A4FF)
        }
        val haloRadius = 430f * scale * (1f + 0.045f * glow)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    haloColor.copy(alpha = 0.16f + 0.18f * glow),
                    haloColor.copy(alpha = 0.055f + 0.05f * glow),
                    Color.Transparent
                ),
                center = haloCenter,
                radius = haloRadius
            ),
            radius = haloRadius,
            center = haloCenter
        )
        // Soft inner white-blue luminance behind head/shoulders for depth.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFFEAF5FF).copy(alpha = 0.10f + 0.10f * glow),
                    Color.Transparent
                ),
                center = Offset(dx(512f), dy(480f)),
                radius = 250f * scale
            ),
            radius = 250f * scale,
            center = Offset(dx(512f), dy(480f))
        )
    }

    val motion = if (v.paused) 0.45f else 1f
    val hairSway = frame.hairSway * motion
    val bodySway = frame.bodySway * motion
    val headTilt = frame.headTiltDegrees * motion
    val headBob = frame.headBob * motion
    val breath = frame.breath * motion

    // ---- Back hair: independent slow sway behind the body ----
    withTransform({
        rotate(
            degrees = hairSway * 0.16f,
            pivot = Offset(dx(512f), dy(330f))
        )
        translate(left = hairSway * 0.55f * scale, top = breath * 0.8f * scale)
    }) {
        drawPart("hair_back")
    }

    // ---- Torso / outfit / dupatta: gentle breathing and body sway ----
    withTransform({
        rotate(
            degrees = bodySway * 0.18f,
            pivot = Offset(dx(512f), dy(1280f))
        )
        translate(left = bodySway * 0.85f * scale, top = -breath * 1.5f * scale)
        scale(
            scaleX = 1f + breath * 0.0035f,
            scaleY = 1f + breath * 0.0030f,
            pivot = Offset(dx(512f), dy(1280f))
        )
    }) {
        drawPart("body_skin")
        drawPart("outfit")
    }
    withTransform({
        rotate(
            degrees = bodySway * 0.22f + hairSway * 0.08f,
            pivot = Offset(dx(640f), dy(720f))
        )
        translate(
            left = (bodySway * 0.85f + hairSway * 0.35f) * scale,
            top = -breath * 1.5f * scale
        )
    }) {
        drawPart("dupatta")
    }

    // ---- Head group: neck pivot, tilt, bob, expressions, blink, gaze, lips ----
    val neckPivot = Offset(dx(512f), dy(620f))
    withTransform({
        rotate(degrees = headTilt, pivot = neckPivot)
        translate(
            left = (bodySway * 0.85f + headTilt * 0.55f) * scale,
            top = (-breath * 1.5f - headBob * 2.4f) * scale
        )
    }) {
        drawPart("head")

        // Dynamic soft cheek blush that follows expressions (subtle, never garish).
        val blushAlpha = (frame.blush * 0.34f).coerceIn(0f, 0.4f)
        if (blushAlpha > 0.01f) {
            for (cx in floatArrayOf(420f, 604f)) {
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFF48694).copy(alpha = blushAlpha),
                            Color(0xFFF48694).copy(alpha = blushAlpha * 0.45f),
                            Color.Transparent
                        ),
                        center = Offset(dx(cx), dy(512f)),
                        radius = 54f * scale
                    ),
                    topLeft = Offset(dx(cx - 56f), dy(512f - 32f)),
                    size = Size(112f * scale, 64f * scale)
                )
            }
        }

        // Eyes: independent eye layers with natural gaze variants + blink crossfade.
        val eyeFromName = "eyes_${frame.eyeFrom}"
        val eyeToName = "eyes_${frame.eyeTo}"
        if (frame.eyeBlend < 0.999f && eyeFromName != eyeToName) {
            drawPart(eyeFromName, alpha = 1f - frame.eyeBlend, filter = FilterQuality.Medium)
            drawPart(eyeToName, alpha = frame.eyeBlend, filter = FilterQuality.Medium)
        } else {
            drawPart(eyeToName, filter = FilterQuality.Medium)
        }

        // Eyebrows: independently lifted and tilted around each own centre.
        val leftBrowPivot = Offset(dx(439f), dy(392f))
        val rightBrowPivot = Offset(dx(587f), dy(392f))
        val lift = -frame.browLift * 7.5f
        withTransform({
            translate(left = 0f, top = lift * scale)
            rotate(degrees = -frame.browTilt, pivot = leftBrowPivot)
        }) {
            drawPart("brow_left")
        }
        withTransform({
            translate(left = 0f, top = lift * scale)
            rotate(degrees = frame.browTilt, pivot = rightBrowPivot)
        }) {
            drawPart("brow_right")
        }

        // Mouth: expression mouth + speaking viseme crossfade and amplitude scale.
        // Viseme overlay is only active when a real speech carrier moves the
        // mouth; silence keeps the closed expression mouth instead of blanking it.
        val hasViseme = frame.visemeTo != "rest"
        val speechAlpha = if (v.speaking && hasViseme) {
            ((frame.mouthOpen - 0.025f) / 0.065f).coerceIn(0f, 1f)
        } else 0f
        if (speechAlpha < 0.995f) {
            val baseAlpha = if (speechAlpha <= 0.004f) 1f else 1f - speechAlpha
            val fromName = frame.mouthFrom
            val toName = frame.mouthTo
            if (frame.mouthBlend < 0.999f && fromName != toName) {
                drawPart(fromName, alpha = baseAlpha * (1f - frame.mouthBlend))
                drawPart(toName, alpha = baseAlpha * frame.mouthBlend)
            } else {
                drawPart(toName, alpha = baseAlpha)
            }
        }
        if (speechAlpha > 0.004f) {
            val openScale = 0.46f + 0.78f * frame.mouthOpen.coerceIn(0f, 1f)
            val visPivot = Offset(dx(512f), dy(558f))
            withTransform({
                scale(
                    scaleX = 0.94f + 0.10f * frame.mouthOpen.coerceIn(0f, 1f),
                    scaleY = openScale,
                    pivot = visPivot
                )
            }) {
                val fromName = "mouth_${frame.visemeFrom}"
                val toName = "mouth_${frame.visemeTo}"
                if (frame.visemeBlend < 0.999f && fromName != toName) {
                    drawPart(fromName, alpha = speechAlpha * (1f - frame.visemeBlend))
                    drawPart(toName, alpha = speechAlpha * frame.visemeBlend)
                } else {
                    drawPart(toName, alpha = speechAlpha)
                }
            }
        }

        // Front hair: attached to the head but with independent lag/sway.
        withTransform({
            rotate(
                degrees = hairSway * 0.12f,
                pivot = Offset(dx(512f), dy(210f))
            )
            translate(left = hairSway * 0.45f * scale, top = 0f)
        }) {
            drawPart("hair_front")
        }

        // Earrings: gentle counter-sway on the head.
        withTransform({
            rotate(
                degrees = -hairSway * 0.22f + headTilt * 0.25f,
                pivot = Offset(dx(512f), dy(430f))
            )
        }) {
            drawPart("earrings")
        }
    }
}

private const val AvatarExpressionsShy = "shy"
