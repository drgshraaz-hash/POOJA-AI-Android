package com.pooja.ai.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.assistant.CommandOutcome
import com.pooja.ai.assistant.MemoryHelper
import com.pooja.ai.assistant.OfflineResponder
import com.pooja.ai.assistant.PendingAction
import com.pooja.ai.assistant.PhoneCommandProcessor
import com.pooja.ai.data.local.ChatMessageEntity
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.repository.AiTurn
import com.pooja.ai.data.repository.ChatHistoryRepository
import com.pooja.ai.data.repository.SmartAiRouter
import com.pooja.ai.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class ChatMessage(
    val text: String,
    val isUser: Boolean
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)
    private val router = SmartAiRouter(settingsRepository)
    private val db = PoojaDatabase.getDatabase(application)
    private val chatRepository = ChatHistoryRepository(db.chatMessageDao())
    private val processor = PhoneCommandProcessor(application)
    private var pendingAction: PendingAction? = null

    var messages = mutableStateOf(listOf<ChatMessage>())
        private set

    var isLoading by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    init {
        viewModelScope.launch {
            chatRepository.allMessages.collectLatest { entities ->
                messages.value = entities.map { ChatMessage(text = it.text, isUser = it.role == "user") }
            }
        }
    }

    fun sendMessage(userPrompt: String, onReply: (String) -> Unit = {}) {
        val prompt = userPrompt.trim()
        if (prompt.isBlank() || isLoading) return
        isLoading = true
        errorMessage = null

        viewModelScope.launch {
            try {
                // ---------- pending confirmation from a previous typed command ----------
                val pending = pendingAction
                if (pending != null) {
                    val n = prompt.lowercase(Locale("hi", "IN"))
                    val noWords = listOf("नहीं", "नही", "मत करो", "मत कर", "रद्द", "कैंसिल", "cancel", "रहने दो", "छोड़ो", "छोडो")
                    val yesWords = listOf("हाँ", "हां", "haan", "yes", "ठीक है", "ठीक", "कर दो", "करदो", "confirm", "कन्फर्म", "बिल्कुल", "जरूर", "ज़रूर")
                    val isNo = noWords.any { n.contains(it) } || n.trim() == "no"
                    val isYes = yesWords.any { n.contains(it) }
                    if (isNo && !isYes) {
                        pendingAction = null
                        chatRepository.save("user", prompt)
                        chatRepository.save("assistant", "ठीक है, रद्द कर दिया।")
                        onReply("ठीक है, रद्द कर दिया।")
                        return@launch
                    }
                    if (isYes) {
                        pendingAction = null
                        chatRepository.save("user", prompt)
                        val result = withContext(Dispatchers.IO) { processor.executePending(pending) }
                        chatRepository.save("assistant", result)
                        onReply(result)
                        return@launch
                    }
                    // Ambiguous answer: drop pending action and treat message as a new request.
                    pendingAction = null
                }

                // ---------- save user message & handle explicit memory preference ----------
                chatRepository.save("user", prompt)
                val savedPreference = try {
                    withContext(Dispatchers.IO) {
                        MemoryHelper.autoSavePreference(db.memoryDao(), prompt)
                    }
                } catch (e: Exception) {
                    null
                }
                val prefix = if (savedPreference != null) "याद रख लिया! " else ""

                // ---------- offline-capable phone commands first ----------
                val outcome = try {
                    withContext(Dispatchers.IO) { processor.handle(prompt) }
                } catch (e: Exception) {
                    null
                }
                when (outcome) {
                    is CommandOutcome.Confirm -> {
                        pendingAction = outcome.action
                        chatRepository.save("assistant", outcome.prompt)
                        onReply(outcome.prompt)
                        return@launch
                    }
                    is CommandOutcome.Reply -> {
                        val reply = prefix + outcome.text
                        chatRepository.save("assistant", reply)
                        onReply(reply)
                        return@launch
                    }
                    null -> Unit
                }

                // ---------- online / offline AI conversation ----------
                if (!processor.isOnline()) {
                    val reply = prefix + OfflineResponder.respond(prompt)
                    chatRepository.save("assistant", reply)
                    onReply(reply)
                    return@launch
                }

                val allMessages = withContext(Dispatchers.IO) { chatRepository.getAllOnce() }
                val history = allMessages.dropLast(1).takeLast(12).map {
                    AiTurn(role = if (it.role == "user") "user" else "assistant", text = it.text)
                }
                val memoryContext = try {
                    withContext(Dispatchers.IO) { MemoryHelper.buildMemoryContext(db.memoryDao()) }
                } catch (e: Exception) {
                    ""
                }
                val result = router.sendMessage(prompt, history, memoryContext)
                result.fold(
                    onSuccess = { aiReply ->
                        val reply = prefix + aiReply.text
                        chatRepository.save("assistant", reply)
                        onReply(reply)
                    },
                    onFailure = { error ->
                        val message = error.localizedMessage ?: "अज्ञात त्रुटि हुई।"
                        errorMessage = message
                        val reply = prefix + "माफ़ कीजिए, अभी जवाब नहीं मिल सका: $message"
                        chatRepository.save("assistant", reply)
                        onReply(reply)
                    }
                )
            } catch (e: Exception) {
                val message = e.localizedMessage ?: "अज्ञात त्रुटि हुई।"
                errorMessage = message
                val reply = "माफ़ कीजिए, कुछ गड़बड़ हो गई: $message"
                try {
                    chatRepository.save("assistant", reply)
                } catch (ignored: Exception) {
                    // Persistence is best-effort.
                }
                onReply(reply)
            } finally {
                isLoading = false
            }
        }
    }

    fun clearHistory() {
        pendingAction = null
        errorMessage = null
        viewModelScope.launch {
            try {
                chatRepository.clearAll()
            } catch (e: Exception) {
                // ignore
            }
        }
    }
}
