package com.pooja.ai.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.data.repository.GeminiRepository
import kotlinx.coroutines.launch

data class ChatMessage(
    val text: String,
    val isUser: Boolean
)

class ChatViewModel : ViewModel() {
    // API key should ideally be read from BuildConfig populated from local.properties
    // For demo/setup purposes, placeholder is used. User will provide real key in local.properties.
    private val repository = GeminiRepository(apiKey = "YOUR_GEMINI_API_KEY")

    var messages = mutableStateOf(listOf<ChatMessage>())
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
            val result = repository.getPoojaResponse(userPrompt)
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
}
