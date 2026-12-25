package com.pooja.ai

import com.pooja.ai.assistant.AssistantMode
import com.pooja.ai.assistant.AvatarExpressions
import com.pooja.ai.ui.components.Avatar2DInput
import com.pooja.ai.ui.components.Avatar2DStateController
import com.pooja.ai.ui.components.AvatarRuntimeBoundary
import com.pooja.ai.ui.components.AvatarRendererKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Avatar2DStateTest {

    @Test
    fun sanitizeMoodFallsBackToNeutral() {
        assertEquals(AvatarExpressions.NEUTRAL, Avatar2DStateController.sanitizeMood(null))
        assertEquals(AvatarExpressions.NEUTRAL, Avatar2DStateController.sanitizeMood("unknown"))
        assertEquals(AvatarExpressions.HAPPY, Avatar2DStateController.sanitizeMood("HAPPY"))
    }

    @Test
    fun lipSyncUsesRealTtsAmplitudeOnlyWhileSpeaking() {
        val speaking = Avatar2DStateController.derive(
            Avatar2DInput(
                mode = AssistantMode.SPEAKING,
                ttsActive = true,
                ttsAmplitude = 0.8f
            ),
            voiceSync = true,
            clockMs = 1000L
        )
        assertTrue(speaking.speaking)
        assertTrue(speaking.mouthOpen > 0.1f)

        val silent = Avatar2DStateController.derive(
            Avatar2DInput(
                mode = AssistantMode.SPEAKING,
                ttsActive = true,
                ttsAmplitude = 0f
            ),
            voiceSync = true,
            clockMs = 1000L
        )
        assertTrue(silent.speaking)
        assertTrue(silent.mouthOpen < 0.05f)

        val notSpeaking = Avatar2DStateController.derive(
            Avatar2DInput(
                mode = AssistantMode.LISTENING,
                ttsActive = false,
                ttsAmplitude = 0.9f
            ),
            voiceSync = true,
            clockMs = 1000L
        )
        assertFalse(notSpeaking.speaking)
        assertEquals(0f, notSpeaking.mouthOpen, 0.0001f)
    }

    @Test
    fun listeningAndThinkingDeriveFromModeAndRecognition() {
        val listening = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.LISTENING, recognitionActive = true),
            clockMs = 500L
        )
        assertTrue(listening.listening)
        assertEquals("Listening", listening.statusLabel)
        assertEquals(AvatarExpressions.ATTENTIVE, listening.mood)

        val listeningInactive = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.LISTENING, recognitionActive = false),
            clockMs = 500L
        )
        assertFalse(listeningInactive.listening)

        val thinking = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.THINKING),
            clockMs = 500L
        )
        assertTrue(thinking.thinking)
        assertEquals("Thinking", thinking.statusLabel)
    }

    @Test
    fun errorModeOverridesMoodAndIsReported() {
        val error = Avatar2DStateController.derive(
            Avatar2DInput(mode = AssistantMode.ERROR, expression = AvatarExpressions.HAPPY),
            clockMs = 0L
        )
        assertTrue(error.error)
        assertEquals(AvatarExpressions.SERIOUS, error.mood)
        assertEquals("Error", error.statusLabel)
        assertTrue(error.glow <= 1f)
    }

    @Test
    fun pausedModeStopsListeningAndShowsPausedLabel() {
        val paused = Avatar2DStateController.derive(
            Avatar2DInput(
                mode = AssistantMode.LISTENING,
                recognitionActive = true,
                isPaused = true
            ),
            clockMs = 100L
        )
        assertFalse(paused.listening)
        assertTrue(paused.paused)
        assertEquals("Paused", paused.statusLabel)
    }

    @Test
    fun animationValuesRemainFiniteAndBounded() {
        val states = listOf(0L, 1234L, 4000L, 39999L).map { clock ->
            Avatar2DStateController.derive(
                Avatar2DInput(
                    mode = AssistantMode.SPEAKING,
                    expression = AvatarExpressions.ROMANTIC,
                    ttsActive = true,
                    ttsAmplitude = 1f
                ),
                clockMs = clock
            )
        }
        states.forEach { state ->
            assertTrue(state.mouthOpen in 0f..1f)
            assertTrue(state.eyeOpen in 0f..1f)
            assertTrue(state.smile in 0f..1f)
            assertTrue(state.glow in 0f..1f)
            assertTrue(state.headTiltDegrees.isFinite())
            assertTrue(state.headBob.isFinite())
            assertTrue(state.bodySway.isFinite())
            assertTrue(state.hairSway.isFinite())
        }
        assertTrue(Avatar2DStateController.isAffectionate(AvatarExpressions.SHY))
        assertFalse(Avatar2DStateController.isAffectionate(AvatarExpressions.NEUTRAL))
    }

    @Test
    fun live2dBoundaryIsHonestAndUnavailableWithoutLicensedAssets() {
        assertEquals(AvatarRendererKind.ANIMATED_2D, AvatarRuntimeBoundary.activeRenderer())
        val missing = AvatarRuntimeBoundary.probeLive2D { false }
        assertFalse(missing.available)
        assertFalse(missing.runtimeBundled)
        assertFalse(missing.modelBundled)
        assertTrue(missing.reason.contains("Live2D Cubism"))

        val assetsPresentButNoRuntime = AvatarRuntimeBoundary.probeLive2D { true }
        assertFalse(assetsPresentButNoRuntime.available)
        assertTrue(assetsPresentButNoRuntime.modelBundled)
        assertFalse(assetsPresentButNoRuntime.runtimeBundled)

        val throwing = AvatarRuntimeBoundary.probeLive2D { throw IllegalStateException("boom") }
        assertFalse(throwing.available)
        assertFalse(throwing.modelBundled)
    }
}
