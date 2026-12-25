package com.pooja.ai.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class AssistantMode {
    OFF,
    WAKE_WORD,
    LISTENING,
    UNDERSTANDING,
    THINKING,
    SPEAKING,
    ERROR
}

/**
 * Visible greeting/status rules. "Hey Durgesh" is only shown while microphone
 * recognition is genuinely active in LISTENING mode — never merely because the
 * service is on or a mode transition is pending.
 */
object AssistantGreeting {
    const val IDLE = "Hello Durgesh"
    const val LISTENING = "Hey Durgesh"

    fun statusText(
        mode: AssistantMode,
        isPaused: Boolean,
        recognitionActive: Boolean,
        fallback: String
    ): String = when {
        isPaused -> IDLE
        mode == AssistantMode.LISTENING && recognitionActive -> LISTENING
        mode == AssistantMode.LISTENING -> IDLE
        mode == AssistantMode.OFF || mode == AssistantMode.WAKE_WORD -> IDLE
        fallback.isBlank() -> IDLE
        else -> fallback
    }
}

/** Process-wide observable assistant state. Updated only from the main thread. */
object PoojaAssistantState {
    var serviceActive by mutableStateOf(false)
    var mode by mutableStateOf(AssistantMode.OFF)
    var statusText by mutableStateOf(AssistantGreeting.IDLE)
    /** True only after SpeechRecognizer.startListening() succeeded and before it ends/errors/cancels. */
    var recognitionActive by mutableStateOf(false)
    var userText by mutableStateOf("")
    var replyText by mutableStateOf("नमस्ते! मैं DREAM AI हूँ। \"Hey DREAM\" या \"सुनो ड्रीम\" बोलिए।")
    var providerInfo by mutableStateOf("")
    var pendingPrompt by mutableStateOf<String?>(null)
    var isPaused by mutableStateOf(false)
    var online by mutableStateOf(true)
    var recognizerInfo by mutableStateOf("")
    var wakeWordEnabled by mutableStateOf(true)
    var continuousConversation by mutableStateOf(true)
    /** Facial expression key mapped to the 3D avatar (see AvatarExpressions). */
    var expression by mutableStateOf(AvatarExpressions.NEUTRAL)

    // ---- Internal diagnostics (real runtime events, never fabricated) ----
    var lastError by mutableStateOf<String?>(null)
    var lastRecognizerEvent by mutableStateOf("idle")
    var recognizerRestartCount by mutableStateOf(0)

    // ---- Real TTS playback state (drives avatar lip-sync; Phase 2) ----
    /**
     * True only between real TTS [UtteranceProgressListener] onStart and
     * onDone/onError/onStop. The avatar mouth must never animate while this is false,
     * even if [mode] is SPEAKING.
     */
    var ttsActive by mutableStateOf(false)
        private set
    /** Increments on each real TTS onStart so the avatar can detect a new utterance. */
    var ttsSession by mutableStateOf(0)
        private set
    /** Increments on every playback event (start / range / finish). */
    var ttsSeq by mutableStateOf(0)
        private set
    /** Exact plain text that was passed to Android TextToSpeech.speak(). */
    var ttsText by mutableStateOf("")
        private set
    var ttsRate by mutableStateOf(1.0f)
        private set
    /** Character offsets from UtteranceProgressListener.onRangeStart (0 when unknown). */
    var ttsRangeStart by mutableStateOf(0)
        private set
    var ttsRangeEnd by mutableStateOf(0)
        private set
    /** Measured RMS amplitude (0..1) from decoded synthesized PCM audio. */
    var ttsAmplitude by mutableStateOf(0f)
        private set
    /** Increments on each real audio amplitude sample; drives avatar updates. */
    var ttsAmplitudeSeq by mutableStateOf(0)
        private set
    /** "pcm-amplitude" when real PCM analysis drives lip-sync; "tts-text-fallback" otherwise. */
    var ttsAudioMode by mutableStateOf("idle")
        private set

    val isListeningNow: Boolean
        get() = !isPaused && mode == AssistantMode.LISTENING && recognitionActive

    /** Real-time visible status used by Voice UI, avatar captions and notifications. */
    fun statusForUi(): String = AssistantGreeting.statusText(
        mode = mode,
        isPaused = isPaused,
        recognitionActive = recognitionActive,
        fallback = statusText
    )

    fun modeLabel(): String = when {
        isPaused -> AssistantGreeting.IDLE
        isListeningNow -> AssistantGreeting.LISTENING
        mode == AssistantMode.OFF || mode == AssistantMode.WAKE_WORD -> AssistantGreeting.IDLE
        mode == AssistantMode.LISTENING -> AssistantGreeting.IDLE
        mode == AssistantMode.UNDERSTANDING -> "समझ रही हूँ"
        mode == AssistantMode.THINKING -> "सोच रही हूँ"
        mode == AssistantMode.SPEAKING -> "बोल रही हूँ"
        mode == AssistantMode.ERROR -> "त्रुटि"
        else -> AssistantGreeting.IDLE
    }

    fun onTtsMode(mode: String) {
        if (mode.isNotBlank()) ttsAudioMode = mode
    }

    fun onTtsStart(text: String, rate: Float) {
        ttsSession += 1
        ttsSeq += 1
        ttsText = text
        ttsRate = rate.coerceIn(0.5f, 2.0f)
        ttsRangeStart = 0
        ttsRangeEnd = 0
        if (ttsAudioMode == "idle") ttsAudioMode = "tts-text-fallback"
        ttsAmplitude = 0f
        ttsAmplitudeSeq += 1
        ttsActive = true
    }

    /** Real PCM amplitude update from the audio playback thread (main thread callback). */
    fun onTtsAmplitude(amplitude: Float) {
        if (!ttsActive) return
        ttsAmplitude = amplitude.coerceIn(0f, 1f)
        ttsAmplitudeSeq += 1
    }

    fun onTtsRange(start: Int, end: Int) {
        if (!ttsActive) return
        ttsRangeStart = start.coerceAtLeast(0)
        ttsRangeEnd = end.coerceAtLeast(ttsRangeStart)
        ttsSeq += 1
    }

    /** Called on TTS onDone / onError / onStop or explicit voice.stop(). */
    fun onTtsFinished() {
        val wasActive = ttsActive
        ttsActive = false
        ttsRangeStart = 0
        ttsRangeEnd = 0
        ttsAmplitude = 0f
        ttsAmplitudeSeq += 1
        ttsAudioMode = "idle"
        if (wasActive) ttsSeq += 1
    }

    fun resetToOff() {
        serviceActive = false
        mode = AssistantMode.OFF
        statusText = AssistantGreeting.IDLE
        recognitionActive = false
        pendingPrompt = null
        isPaused = false
        ttsActive = false
        ttsRangeStart = 0
        ttsRangeEnd = 0
        ttsAmplitude = 0f
        ttsAudioMode = "idle"
        expression = AvatarExpressions.NEUTRAL
        lastRecognizerEvent = "stopped"
    }
}
