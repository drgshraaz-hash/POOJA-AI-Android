package com.pooja.ai

import com.pooja.ai.assistant.AssistantMode
import com.pooja.ai.assistant.AvatarExpressions
import com.pooja.ai.ui.components.Avatar2DInput
import com.pooja.ai.ui.components.Avatar2DStateController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Avatar2DLayeredTest {

    @Test
    fun allRequiredExpressionsAreRecognizedWithDistinctMouthShapes() {
        val required = listOf(
            "neutral", "happy", "friendly", "listening", "thinking", "speaking",
            "laugh", "laughing", "surprised", "concerned", "sad", "caring", "romantic"
        )
        required.forEach { expression ->
            assertEquals(expression, Avatar2DStateController.sanitizeMood(expression))
        }
        assertEquals("mouth_laugh", Avatar2DStateController.mouthExpressionForMood("laugh"))
        assertEquals("mouth_laugh", Avatar2DStateController.mouthExpressionForMood("laughing"))
        assertEquals("mouth_smile", Avatar2DStateController.mouthExpressionForMood("friendly"))
        assertEquals("mouth_smile", Avatar2DStateController.mouthExpressionForMood("happy"))
        assertEquals("mouth_smile", Avatar2DStateController.mouthExpressionForMood("listening"))
        assertEquals("mouth_surprised", Avatar2DStateController.mouthExpressionForMood("surprised"))
        assertEquals("mouth_concerned", Avatar2DStateController.mouthExpressionForMood("concerned"))
        assertEquals("mouth_sad", Avatar2DStateController.mouthExpressionForMood("sad"))
        assertEquals("mouth_caring", Avatar2DStateController.mouthExpressionForMood("caring"))
        assertEquals("mouth_romantic", Avatar2DStateController.mouthExpressionForMood("romantic"))
        assertEquals("mouth_neutral", Avatar2DStateController.mouthExpressionForMood("neutral"))
    }

    @Test
    fun blinkIsNaturalBoundedAndOccasionallyDoubleBlinks() {
        var maxCoverage = 0f
        var doubleBlinkCycles = 0
        val firstClosureOffsets = mutableListOf<Long>()
        for (cycle in 0L until 8L) {
            val base = cycle * 4800L
            var episodes = 0
            var wasCovered = false
            var firstClosed = -1L
            for (ms in 0L until 4800L step 10L) {
                val coverage = Avatar2DStateController.blinkCoverage(base + ms)
                assertTrue(coverage in 0f..1f)
                if (coverage > maxCoverage) maxCoverage = coverage
                val covered = coverage >= 0.65f
                if (covered && !wasCovered) {
                    episodes++
                    if (firstClosed < 0L) firstClosed = ms
                }
                wasCovered = covered
            }
            assertEquals("each cycle must blink at least once", true, episodes >= 1)
            assertTrue("no cycle should machine-gun blink", episodes <= 2)
            if (episodes == 2) doubleBlinkCycles++
            if (firstClosed >= 0L) firstClosureOffsets += firstClosed
        }
        assertTrue("blink must fully close the eye", maxCoverage >= 0.99f)
        assertTrue("double blink should occur occasionally", doubleBlinkCycles >= 1)
        assertTrue("blink timing should vary between cycles", firstClosureOffsets.distinct().size > 1)
    }

    @Test
    fun speakingVisemesComeFromRealTtsTextRangeBeforeAmplitudeFallback() {
        fun visemeFor(text: String, start: Int, end: Int, amplitude: Float = 0.8f): String =
            Avatar2DStateController.derive(
                Avatar2DInput(
                    mode = AssistantMode.SPEAKING,
                    ttsActive = true,
                    ttsAmplitude = amplitude,
                    ttsText = text,
                    ttsRangeStart = start,
                    ttsRangeEnd = end,
                    ttsAudioMode = "tts-text-fallback"
                ),
                clockMs = 1000L
            ).mouthViseme

        assertEquals("aa", visemeFor("आओ", 0, 2))
        assertEquals("ee", visemeFor("ईख", 0, 2))
        assertEquals("oo", visemeFor("ओर", 0, 2))
        assertEquals("mm", visemeFor("मन", 0, 2))
        assertEquals("fv", visemeFor("फल", 0, 2))
        assertEquals("ss", visemeFor("सच", 0, 2))
        assertEquals("nn", visemeFor("नल", 0, 2))

        // Punctuation/whitespace-only ranges fall back to real amplitude analysis.
        val punctuation = Avatar2DStateController.derive(
            Avatar2DInput(
                mode = AssistantMode.SPEAKING,
                ttsActive = true,
                ttsAmplitude = 0.8f,
                ttsText = " , ",
                ttsRangeStart = 0,
                ttsRangeEnd = 3
            ),
            clockMs = 1000L
        )
        assertTrue(punctuation.mouthViseme in Avatar2DStateController.SUPPORTED_VISEMES)
        assertNotEquals("rest", punctuation.mouthViseme)

        // Silence closes the mouth even while the TTS stream is active.
        val silent = Avatar2DStateController.derive(
            Avatar2DInput(
                mode = AssistantMode.SPEAKING,
                ttsActive = true,
                ttsAmplitude = 0f,
                ttsText = "आओ",
                ttsRangeStart = 0,
                ttsRangeEnd = 2
            ),
            clockMs = 1000L
        )
        assertTrue(silent.speaking)
        assertEquals("rest", silent.mouthViseme)
        assertEquals(0f, silent.mouthOpen, 0.0001f)

        // Quiet amplitude below the viseme gate stays closed (no fake mouth movement).
        val quiet = Avatar2DStateController.derive(
            Avatar2DInput(
                mode = AssistantMode.SPEAKING,
                ttsActive = true,
                ttsAmplitude = 0.01f,
                ttsText = "hello",
                ttsRangeStart = 0,
                ttsRangeEnd = 5
            ),
            clockMs = 1000L
        )
        assertEquals("rest", quiet.mouthViseme)
    }

    @Test
    fun gazeBlinkAndSleepAreDerivedFromModeNotRandomness() {
        val thinkingUp = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.THINKING), clockMs = 1000L
        )
        val thinkingRight = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.THINKING), clockMs = 1800L
        )
        val thinkingLeft = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.THINKING), clockMs = 3300L
        )
        assertEquals("open_up", thinkingUp.eyeShape)
        assertEquals("open_right", thinkingRight.eyeShape)
        assertEquals("open_left", thinkingLeft.eyeShape)
        assertTrue(thinkingUp.thinking)

        val listening = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.LISTENING, recognitionActive = true), clockMs = 1000L
        )
        assertEquals("open", listening.eyeShape)

        val idleSaccade = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.WAKE_WORD), clockMs = 2500L
        )
        assertEquals("open_right", idleSaccade.eyeShape)

        val sleeping = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.LISTENING, recognitionActive = true, isPaused = true),
            clockMs = 1000L
        )
        assertTrue(sleeping.sleeping)
        assertEquals("closed", sleeping.eyeShape)
    }

    @Test
    fun expressionsDriveEyesBrowsBlushAndMood() {
        val surprised = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.SPEAKING, expression = "surprised", ttsActive = false),
            clockMs = 1000L
        )
        assertEquals("wide", surprised.eyeShape)
        assertEquals("mouth_surprised", surprised.mouthExpression)
        assertTrue(surprised.browLift > 0.8f)

        val laughing = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.SPEAKING, expression = "laughing"),
            clockMs = 1000L
        )
        assertEquals("smile", laughing.eyeShape)
        assertEquals("mouth_laugh", laughing.mouthExpression)
        assertTrue(laughing.smile > 0.85f)

        val sad = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.SPEAKING, expression = "sad"),
            clockMs = 1000L
        )
        assertEquals("mouth_sad", sad.mouthExpression)
        assertTrue(sad.browTilt > 0f)

        val concerned = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.SPEAKING, expression = "concerned"),
            clockMs = 1000L
        )
        assertEquals("mouth_concerned", concerned.mouthExpression)
        assertTrue(concerned.browTilt > 0f)

        val caring = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.SPEAKING, expression = "caring"),
            clockMs = 1000L
        )
        assertEquals("mouth_caring", caring.mouthExpression)
        assertTrue(caring.smile > 0.5f)

        val romantic = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.SPEAKING, expression = AvatarExpressions.ROMANTIC),
            clockMs = 1000L
        )
        assertEquals("mouth_romantic", romantic.mouthExpression)
        assertTrue(romantic.blush > 0.6f)
        assertTrue(romantic.glow > 0f)

        val serious = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.SPEAKING, expression = AvatarExpressions.SERIOUS),
            clockMs = 1000L
        )
        assertEquals("mouth_neutral", serious.mouthExpression)
        assertTrue(serious.browTilt < 0f)
    }

    @Test
    fun layeredAssetManifestIsCompleteAndHasNoPreviewImagesInApkAssets() {
        val assetsDir = File("src/main/assets/avatar2d")
        val manifest = File(assetsDir, "manifest.json")
        assertTrue("avatar2d manifest missing: ${manifest.absolutePath}", manifest.isFile)
        val text = manifest.readText()
        val names = Regex("\"([a-z0-9_]+)\"\\s*:\\s*\\{\\s*\"x\"")
            .findAll(text)
            .map { it.groupValues[1] }
            .toSet()
        val required = setOf(
            "hair_back", "body_skin", "outfit", "dupatta", "head", "hair_front", "earrings",
            "brow_left", "brow_right", "eyes_open", "eyes_half", "eyes_closed", "eyes_smile", "eyes_wide",
            "eyes_open_left", "eyes_open_right", "eyes_open_up", "eyes_open_down",
            "mouth_neutral", "mouth_smile", "mouth_laugh", "mouth_surprised", "mouth_concerned",
            "mouth_sad", "mouth_caring", "mouth_romantic", "mouth_rest",
            "mouth_aa", "mouth_ee", "mouth_oo", "mouth_fv", "mouth_ss", "mouth_nn", "mouth_mm"
        )
        val missing = required.filter { it !in names }
        assertTrue("manifest missing layers: $missing", missing.isEmpty())
        required.forEach { name ->
            val png = File(assetsDir, "$name.png")
            assertTrue("missing layer PNG: ${png.absolutePath}", png.isFile)
            assertTrue("empty layer PNG: ${png.absolutePath}", png.length() > 100L)
        }
        assertTrue("canvas width/height metadata missing", text.contains("\"width\": 1024") && text.contains("\"height\": 1280"))
        assertFalse("preview sheets must not ship in APK assets", File(assetsDir, "previews").exists())
        assertFalse(File(assetsDir, "preview_neutral.png").exists())
    }
}
