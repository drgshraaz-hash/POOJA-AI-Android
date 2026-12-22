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

    fun modeLabel(): String = when (mode) {
        AssistantMode.OFF -> "बंद"
        AssistantMode.WAKE_WORD -> "Wake Word का इंतज़ार"
        AssistantMode.LISTENING -> "सुन रही हूँ"
        AssistantMode.UNDERSTANDING -> "समझ रही हूँ"
        AssistantMode.THINKING -> "सोच रही हूँ"
        AssistantMode.SPEAKING -> "बोल रही हूँ"
        AssistantMode.ERROR -> "त्रुटि"
    }

    fun resetToOff() {
        serviceActive = false
        mode = AssistantMode.OFF
        statusText = "Assistant बंद है। \"बोलिए\" दबाकर शुरू करें।"
        pendingPrompt = null
        isPaused = false
    }
}
