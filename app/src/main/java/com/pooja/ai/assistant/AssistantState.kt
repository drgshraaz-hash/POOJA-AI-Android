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

/** Process-wide observable assistant state. Updated only from the main thread. */
object PoojaAssistantState {
    var serviceActive by mutableStateOf(false)
    var mode by mutableStateOf(AssistantMode.OFF)
    var statusText by mutableStateOf("Assistant बंद है। \"बोलिए\" दबाकर शुरू करें।")
    var userText by mutableStateOf("")
    var replyText by mutableStateOf("नमस्ते! मैं पूजा हूँ। \"Hey POOJA\" या \"सुनो पूजा\" बोलिए।")
    var providerInfo by mutableStateOf("")
    var pendingPrompt by mutableStateOf<String?>(null)
    var isPaused by mutableStateOf(false)
    var online by mutableStateOf(true)
    var recognizerInfo by mutableStateOf("")
    var wakeWordEnabled by mutableStateOf(true)
    var continuousConversation by mutableStateOf(true)
    /** Facial expression key mapped to the 3D avatar (see AvatarExpressions). */
    var expression by mutableStateOf(AvatarExpressions.NEUTRAL)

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

    fun modeLabel(): String = when (mode) {
        AssistantMode.OFF -> "बंद"
        AssistantMode.WAKE_WORD -> "Wake Word का इंतज़ार"
        AssistantMode.LISTENING -> "सुन रही हूँ"
        AssistantMode.UNDERSTANDING -> "समझ रही हूँ"
        AssistantMode.THINKING -> "सोच रही हूँ"
        AssistantMode.SPEAKING -> "बोल रही हूँ"
        AssistantMode.ERROR -> "त्रुटि"
    }

    fun onTtsStart(text: String, rate: Float) {
        ttsSession += 1
        ttsSeq += 1
        ttsText = text
        ttsRate = rate.coerceIn(0.5f, 2.0f)
        ttsRangeStart = 0
        ttsRangeEnd = 0
        ttsActive = true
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
        if (wasActive) ttsSeq += 1
    }

    fun resetToOff() {
        serviceActive = false
        mode = AssistantMode.OFF
        statusText = "Assistant बंद है। \"बोलिए\" दबाकर शुरू करें।"
        pendingPrompt = null
        isPaused = false
        ttsActive = false
        ttsRangeStart = 0
        ttsRangeEnd = 0
        expression = AvatarExpressions.NEUTRAL
    }
}
