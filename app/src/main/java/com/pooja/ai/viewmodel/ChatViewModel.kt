package com.pooja.ai.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.data.repository.AiRepository
import com.pooja.ai.data.settings.SettingsRepository
import kotlinx.coroutines.launch

data class ChatMessage(
    val text: String,
    val isUser: Boolean
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val aiRepository = AiRepository()
    private val settingsRepository = SettingsRepository(application)

    var messages by mutableStateOf(listOf<ChatMessage>())
        private set

    var isLoading by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    fun sendMessage(userPrompt: String, onReply: (String) -> Unit = {}) {
        if (userPrompt.isBlank()) return

        val userMsg = ChatMessage(text = userPrompt, isUser = true)
        messages.value = messages.value + userMsg
        isLoading = true
        errorMessage = null

        viewModelScope.launch {
            val config = settingsRepository.currentConfig()
            val personality = settingsRepository.getPersonality()
            val result = aiRepository.sendMessage(config, personality, userPrompt)
            isLoading = false
            result.fold(
                onSuccess = { reply ->
                    val poojaMsg = ChatMessage(text = reply, isUser = false)
                    messages.value = messages.value + poojaMsg
                    onReply(reply)
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage ?: "अज्ञात त्रुटि हुई।"
                    val errorMsg = ChatMessage(text = "माफ़ कीजिए, ${errorMessage}", isUser = false)
                    messages.value = messages.value + errorMsg
                    onReply(errorMsg.text)
                }
            )
        }
    }

    fun clearHistory() {
        messages.value = emptyList()
        errorMessage = null
    }
}
