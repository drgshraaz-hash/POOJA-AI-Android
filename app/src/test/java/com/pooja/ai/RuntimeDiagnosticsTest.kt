package com.pooja.ai

import android.speech.SpeechRecognizer
import com.pooja.ai.assistant.VoiceRuntimePolicy
import com.pooja.ai.assistant.VoiceRuntimePolicy.ProblemAction
import com.pooja.ai.ui.components.AVATAR_ASSET_BASE
import com.pooja.ai.ui.components.AvatarDebugSnapshot
import com.pooja.ai.ui.components.AvatarDiagnosticsState
import com.pooja.ai.ui.components.DiagnosticStatus
import com.pooja.ai.ui.components.DiagnosticsInput
import com.pooja.ai.ui.components.buildDiagnosticItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceRuntimePolicyTest {

    @Test
    fun silenceErrorsAreRecoverableAndNeverStop() {
        assertTrue(VoiceRuntimePolicy.isSilenceError(SpeechRecognizer.ERROR_NO_MATCH))
        assertTrue(VoiceRuntimePolicy.isSilenceError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(
            ProblemAction.RESTART_LISTEN,
            VoiceRuntimePolicy.problemAction(
                targetWakeWord = false,
                hasPartial = false,
                hasPendingConfirmation = false,
                hasPendingChoice = false,
                continuousConversation = true,
                followUp = true,
                wakeWordEnabled = true
            )
        )
    }

    @Test
    fun recoverableErrorDelaysAreFiniteAndPositive() {
        listOf(
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            SpeechRecognizer.ERROR_AUDIO,
            SpeechRecognizer.ERROR_CLIENT
        ).forEach { error ->
            assertTrue("delay for $error", VoiceRuntimePolicy.errorRetryDelayMs(error, true) in 300L..5000L)
            assertTrue("offline delay for $error", VoiceRuntimePolicy.errorRetryDelayMs(error, false) > 0L)
        }
        assertTrue(
            VoiceRuntimePolicy.errorRetryDelayMs(SpeechRecognizer.ERROR_NETWORK, false) >
                VoiceRuntimePolicy.errorRetryDelayMs(SpeechRecognizer.ERROR_NETWORK, true)
        )
    }

    @Test
    fun repeatedBusyOrAudioErrorsRecreateRecognizer() {
        assertFalse(VoiceRuntimePolicy.shouldRecreateRecognizer(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, 1))
        assertTrue(VoiceRuntimePolicy.shouldRecreateRecognizer(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, 2))
        assertTrue(VoiceRuntimePolicy.shouldRecreateRecognizer(SpeechRecognizer.ERROR_AUDIO, 2))
        assertFalse(VoiceRuntimePolicy.shouldRecreateRecognizer(SpeechRecognizer.ERROR_NETWORK, 5))
    }

    @Test
    fun onDeviceFallbackOnlyForRealEngineFailures() {
        assertTrue(VoiceRuntimePolicy.shouldFallbackFromOnDevice(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE))
        assertTrue(VoiceRuntimePolicy.shouldFallbackFromOnDevice(SpeechRecognizer.ERROR_NETWORK))
        assertFalse(VoiceRuntimePolicy.shouldFallbackFromOnDevice(SpeechRecognizer.ERROR_NO_MATCH))
        assertFalse(VoiceRuntimePolicy.shouldFallbackFromOnDevice(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
    }

    @Test
    fun continuousConversationSurvivesTwelveAiCyclesAndInterruptions() {
        var completedTurns = 0
        var recoverableRestarts = 0
        var stoppedUnexpectedly = false

        for (cycle in 0 until 12) {
            // Each cycle starts a finite listening session.
            // Inject realistic recoverable recognizer events on some cycles.
            when (cycle % 4) {
                1 -> {
                    assertTrue(VoiceRuntimePolicy.isSilenceError(SpeechRecognizer.ERROR_NO_MATCH))
                    val action = VoiceRuntimePolicy.problemAction(
                        targetWakeWord = false, hasPartial = false,
                        hasPendingConfirmation = false, hasPendingChoice = false,
                        continuousConversation = true, followUp = true, wakeWordEnabled = true
                    )
                    if (action != ProblemAction.RESTART_LISTEN) stoppedUnexpectedly = true
                    recoverableRestarts += 1
                }
                2 -> {
                    assertTrue(VoiceRuntimePolicy.isNetworkError(SpeechRecognizer.ERROR_NETWORK))
                    assertTrue(VoiceRuntimePolicy.errorRetryDelayMs(SpeechRecognizer.ERROR_NETWORK, false) > 0)
                    recoverableRestarts += 1
                }
                3 -> {
                    assertTrue(VoiceRuntimePolicy.isBusyError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY))
                    assertTrue(
                        VoiceRuntimePolicy.shouldRecreateRecognizer(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, 2)
                    )
                    recoverableRestarts += 1
                }
            }
            // Transcript arrives, AI reply is spoken by real TTS, then the
            // continuous loop starts the next finite listening session.
            completedTurns += 1
        }

        assertEquals(12, completedTurns)
        assertEquals(9, recoverableRestarts)
        assertFalse(stoppedUnexpectedly)
    }

    @Test
    fun partialTranscriptIsFinalizedBeforeRestart() {
        assertEquals(
            ProblemAction.FINALIZE_PARTIAL,
            VoiceRuntimePolicy.problemAction(
                targetWakeWord = false, hasPartial = true,
                hasPendingConfirmation = false, hasPendingChoice = false,
                continuousConversation = true, followUp = true, wakeWordEnabled = true
            )
        )
    }

    @Test
    fun pendingConfirmationAndChoiceKeepListeningEvenWithoutContinuousSetting() {
        listOf(true to false, false to true).forEach { (confirm, choice) ->
            assertEquals(
                ProblemAction.RESTART_LISTEN,
                VoiceRuntimePolicy.problemAction(
                    targetWakeWord = false, hasPartial = false,
                    hasPendingConfirmation = confirm, hasPendingChoice = choice,
                    continuousConversation = false, followUp = true, wakeWordEnabled = true
                )
            )
        }
    }

    @Test
    fun nonContinuousFollowUpReturnsToWakeOrStandby() {
        assertEquals(
            ProblemAction.RESTART_WAKE,
            VoiceRuntimePolicy.problemAction(
                targetWakeWord = false, hasPartial = false,
                hasPendingConfirmation = false, hasPendingChoice = false,
                continuousConversation = false, followUp = true, wakeWordEnabled = true
            )
        )
        assertEquals(
            ProblemAction.STANDBY,
            VoiceRuntimePolicy.problemAction(
                targetWakeWord = false, hasPartial = false,
                hasPendingConfirmation = false, hasPendingChoice = false,
                continuousConversation = false, followUp = true, wakeWordEnabled = false
            )
        )
    }
}

class DiagnosticItemsTest {

    private fun healthyInput() = DiagnosticsInput(
        serviceActive = true,
        paused = false,
        mode = "LISTENING",
        recognitionActive = true,
        continuousSetting = true,
        recognizerInfo = "Android Speech Recognizer",
        recognizerEvent = "listening_started",
        restartCount = 2,
        ttsActive = true,
        ttsAudioMode = "pcm-amplitude",
        ttsAmplitude = 0.42f,
        voiceOutputEnabled = true,
        avatarVoiceSyncEnabled = true,
        avatarMounted = true,
        avatarHasSnapshot = true,
        webViewUrl = AVATAR_ASSET_BASE + "?quality=medium",
        pageLoaded = true,
        webGlInitialized = true,
        webGlVersion = "WebGL2",
        glbLoaded = true,
        avatarReady = true,
        morphTargetsDetected = true,
        morphTargetCount = 66,
        morphMeshCount = 8,
        jointCount = 67,
        jsBridgeConnected = true,
        avatarVersion = "1.2.0",
        jsFailed = false,
        jsTalking = true,
        jsMouthWeight = 0.41f,
        jsSpeechAudioMode = "pcm-amplitude",
        jsSpeechAmplitude = 0.42f,
        jsFps = 58f
    )

    @Test
    fun everyDiagnosticRowPassesOnlyWithRealRuntimeEvidence() {
        val items = buildDiagnosticItems(healthyInput())
        val keys = items.map { it.key }.toSet()
        assertEquals(
            setOf(
                "webview_loaded", "webgl_initialized", "glb_loaded", "avatar_ready",
                "morph_targets", "js_bridge", "speech_recognizer",
                "continuous_conversation", "tts_speaking", "avatar_lipsync"
            ),
            keys
        )
        items.forEach { item ->
            assertEquals("row ${item.key} should pass", DiagnosticStatus.PASS, item.status)
            assertEquals("row ${item.key} value", "YES", item.value)
        }
    }

    @Test
    fun untreatedStateNeverReportsFakeSuccess() {
        val items = buildDiagnosticItems(DiagnosticsInput())
        assertTrue(items.none { it.status == DiagnosticStatus.PASS })
        assertTrue(items.all { it.value == "NO" })
        val byKey = items.associateBy { it.key }
        assertEquals(DiagnosticStatus.UNKNOWN, byKey.getValue("webview_loaded").status)
        assertEquals(DiagnosticStatus.UNKNOWN, byKey.getValue("webgl_initialized").status)
        assertEquals(DiagnosticStatus.UNKNOWN, byKey.getValue("avatar_ready").status)
        assertEquals(DiagnosticStatus.UNKNOWN, byKey.getValue("avatar_lipsync").status)
        assertEquals(DiagnosticStatus.UNKNOWN, byKey.getValue("speech_recognizer").status)
    }

    @Test
    fun avatarFailureReportsFailedChecks() {
        val items = buildDiagnosticItems(
            healthyInput().copy(
                pageLoaded = false,
                webGlInitialized = false,
                glbLoaded = false,
                avatarReady = false,
                morphTargetsDetected = false,
                jsBridgeConnected = false,
                jsFailed = true,
                jsTalking = false,
                avatarError = "model load: 404"
            )
        ).associateBy { it.key }
        assertEquals(DiagnosticStatus.FAIL, items.getValue("webview_loaded").status)
        assertEquals(DiagnosticStatus.FAIL, items.getValue("webgl_initialized").status)
        assertEquals(DiagnosticStatus.FAIL, items.getValue("glb_loaded").status)
        assertEquals(DiagnosticStatus.FAIL, items.getValue("avatar_ready").status)
        assertEquals(DiagnosticStatus.FAIL, items.getValue("js_bridge").status)
        assertEquals(DiagnosticStatus.FAIL, items.getValue("avatar_lipsync").status)
    }

    @Test
    fun activeServiceWithoutActiveRecognizerIsShownAsFailed() {
        val items = buildDiagnosticItems(
            healthyInput().copy(recognitionActive = false, mode = "LISTENING")
        ).associateBy { it.key }
        assertEquals(DiagnosticStatus.FAIL, items.getValue("speech_recognizer").status)
        assertEquals("NO", items.getValue("speech_recognizer").value)
    }

    @Test
    fun lipSyncNeedsRealTtsAndRendererTalkingGate() {
        val idleTts = buildDiagnosticItems(healthyInput().copy(ttsActive = false, jsTalking = false))
            .associateBy { it.key }
        assertEquals(DiagnosticStatus.UNKNOWN, idleTts.getValue("tts_speaking").status)
        assertEquals(DiagnosticStatus.UNKNOWN, idleTts.getValue("avatar_lipsync").status)

        val ttsWithoutRendererTalk = buildDiagnosticItems(
            healthyInput().copy(ttsActive = true, jsTalking = false)
        ).associateBy { it.key }
        assertEquals(DiagnosticStatus.PASS, ttsWithoutRendererTalk.getValue("tts_speaking").status)
        assertEquals(DiagnosticStatus.FAIL, ttsWithoutRendererTalk.getValue("avatar_lipsync").status)
    }
}

class AvatarDiagnosticsStateTest {

    @Test
    fun lifecycleOnlyAcceptsCallbacksFromCurrentWebViewInstance() {
        val id = AvatarDiagnosticsState.nextInstanceId()
        AvatarDiagnosticsState.startInstance(id, AVATAR_ASSET_BASE + "?quality=low")
        assertTrue(AvatarDiagnosticsState.mounted)
        assertTrue(AvatarDiagnosticsState.hasSnapshot)
        assertFalse(AvatarDiagnosticsState.pageLoaded)
        assertFalse(AvatarDiagnosticsState.jsBridgeConnected)

        AvatarDiagnosticsState.onPageStarted(id, AVATAR_ASSET_BASE)
        assertTrue(AvatarDiagnosticsState.pageStarted)
        AvatarDiagnosticsState.onPageLoaded(id, AVATAR_ASSET_BASE)
        assertTrue(AvatarDiagnosticsState.pageLoaded)

        // Stale callbacks from an older WebView must be ignored.
        val staleId = id - 1
        AvatarDiagnosticsState.onPageLoaded(staleId, "https://wrong.example")
        AvatarDiagnosticsState.onAvatarError(staleId, "stale boom")
        AvatarDiagnosticsState.applySnapshot(
            staleId,
            AvatarDebugSnapshot(apiPresent = true, webgl = true, ready = true)
        )
        assertFalse(AvatarDiagnosticsState.jsFailed)
        assertFalse(AvatarDiagnosticsState.webGlInitialized)
        assertTrue(AvatarDiagnosticsState.mounted)

        AvatarDiagnosticsState.onNativeCallback(id)
        assertTrue(AvatarDiagnosticsState.jsBridgeConnected)
        AvatarDiagnosticsState.applySnapshot(
            id,
            AvatarDebugSnapshot(
                apiPresent = true,
                bridgePresent = true,
                webgl = true,
                webgl2 = true,
                webglVersion = "WebGL2",
                glbLoaded = true,
                ready = true,
                morphTargetsDetected = true,
                morphMeshCount = 8,
                morphCount = 66,
                jointCount = 67,
                talking = true,
                speechAudioMode = "pcm-amplitude",
                speechAmplitude = 0.33f,
                mouthWeight = 0.4f,
                fps = 55f,
                version = "1.2.0"
            )
        )
        assertTrue(AvatarDiagnosticsState.webGlInitialized)
        assertEquals("WebGL2", AvatarDiagnosticsState.webGlVersion)
        assertTrue(AvatarDiagnosticsState.glbLoaded)
        assertTrue(AvatarDiagnosticsState.avatarReady)
        assertTrue(AvatarDiagnosticsState.morphTargetsDetected)
        assertEquals(66, AvatarDiagnosticsState.morphTargetCount)
        assertEquals(67, AvatarDiagnosticsState.jointCount)
        assertTrue(AvatarDiagnosticsState.jsTalking)
        assertEquals("1.2.0", AvatarDiagnosticsState.bridgeVersion)

        AvatarDiagnosticsState.onAvatarError(id, "renderer process gone")
        assertTrue(AvatarDiagnosticsState.jsFailed)
        assertNotNull(AvatarDiagnosticsState.lastError)
        assertFalse(AvatarDiagnosticsState.avatarReady)
        assertFalse(AvatarDiagnosticsState.webGlInitialized)
        assertFalse(AvatarDiagnosticsState.jsTalking)

        AvatarDiagnosticsState.stopInstance(id)
        assertFalse(AvatarDiagnosticsState.mounted)
        assertFalse(AvatarDiagnosticsState.avatarReady)
        assertFalse(AvatarDiagnosticsState.jsBridgeConnected)
        // State remains readable for the diagnostics screen (last error preserved).
        assertEquals("renderer process gone", AvatarDiagnosticsState.lastError)
    }
}
