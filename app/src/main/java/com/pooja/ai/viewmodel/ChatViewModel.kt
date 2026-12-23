package com.pooja.ai.viewmodel

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.assistant.CommandOutcome
import com.pooja.ai.assistant.MemoryHelper
import com.pooja.ai.assistant.OfflineResponder
import com.pooja.ai.assistant.PendingAction
import com.pooja.ai.assistant.PhoneCommandProcessor
import com.pooja.ai.assistant.RequestRouter
import com.pooja.ai.data.local.ChatMessageEntity
import com.pooja.ai.data.local.ConversationEntity
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.repository.AiAttachment
import com.pooja.ai.data.repository.AiTurn
import com.pooja.ai.data.repository.ConversationRepository
import com.pooja.ai.data.repository.SmartAiRouter
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.Personality
import com.pooja.ai.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class ChatUiState(
    val conversations: List<ConversationEntity> = emptyList(),
    val activeConversationId: Long? = null,
    val messages: List<ChatMessageEntity> = emptyList(),
    val isGenerating: Boolean = false,
    val streamingText: String? = null,
    val statusText: String = "",
    val error: String? = null,
    val pendingAttachments: List<AiAttachment> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<ConversationEntity> = emptyList(),
    val activeProvider: AiProvider = AiProvider.GEMINI,
    val personality: Personality = Personality.SWEET_CARING
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)
    private val db = PoojaDatabase.getDatabase(application)
    private val conversationsRepository = ConversationRepository(db, settingsRepository)
    private val router = SmartAiRouter(settingsRepository)
    private val processor = PhoneCommandProcessor(application)

    private val _state = MutableStateFlow(
        ChatUiState(
            activeProvider = settingsRepository.getProvider(),
            personality = settingsRepository.getPersonality()
        )
    )
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var pendingAction: PendingAction? = null
    private var generateJob: Job? = null
    private var messagesJob: Job? = null
    private var searchJob: Job? = null
    private var activeConversationId: Long? = null
    private var activeGeneration = 0

    init {
        viewModelScope.launch {
            conversationsRepository.allConversations().collect { list ->
                _state.update { it.copy(conversations = list) }
            }
        }
        viewModelScope.launch {
            val conversation = withContext(Dispatchers.IO) {
                conversationsRepository.ensureActiveConversation()
            }
            openConversation(conversation.id)
        }
    }

    fun refreshConfig() {
        _state.update {
            it.copy(
                activeProvider = settingsRepository.getProvider(),
                personality = settingsRepository.getPersonality()
            )
        }
    }

    private fun openConversation(id: Long) {
        activeConversationId = id
        _state.update {
            it.copy(
                activeConversationId = id,
                messages = emptyList(),
                error = null,
                pendingAttachments = emptyList(),
                streamingText = null,
                statusText = ""
            )
        }
        messagesJob?.cancel()
        messagesJob = viewModelScope.launch {
            conversationsRepository.messagesFor(id).collect { messages ->
                if (activeConversationId == id) {
                    _state.update { it.copy(messages = messages) }
                }
            }
        }
    }

    private suspend fun ensureActiveConversationId(): Long {
        val conversation = withContext(Dispatchers.IO) {
            conversationsRepository.ensureActiveConversation()
        }
        if (activeConversationId != conversation.id) {
            openConversation(conversation.id)
        }
        return conversation.id
    }

    fun newChat() {
        if (_state.value.isGenerating) stopGeneration()
        viewModelScope.launch {
            val current = _state.value
            if (current.messages.isEmpty() && current.activeConversationId != null) {
                _state.update { it.copy(error = null, pendingAttachments = emptyList()) }
                return@launch
            }
            val conversation = withContext(Dispatchers.IO) {
                conversationsRepository.createConversation()
            }
            openConversation(conversation.id)
        }
    }

    fun selectConversation(id: Long) {
        if (id == activeConversationId) return
        if (_state.value.isGenerating) stopGeneration()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { conversationsRepository.selectConversation(id) }
            openConversation(id)
        }
    }

    fun deleteConversation(id: Long) {
        if (_state.value.isGenerating) stopGeneration()
        viewModelScope.launch {
            val wasActive = id == activeConversationId
            withContext(Dispatchers.IO) { conversationsRepository.deleteConversation(id) }
            if (wasActive) {
                val next = withContext(Dispatchers.IO) {
                    conversationsRepository.ensureActiveConversation()
                }
                openConversation(next.id)
            }
            refreshSearchResults()
        }
    }

    fun renameConversation(id: Long, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { conversationsRepository.renameConversation(id, title) }
            refreshSearchResults()
        }
    }

    fun setSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _state.update { it.copy(searchResults = emptyList()) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(220)
            val results = withContext(Dispatchers.IO) {
                conversationsRepository.searchConversations(query)
            }
            if (_state.value.searchQuery == query) {
                _state.update { it.copy(searchResults = results) }
            }
        }
    }

    private suspend fun refreshSearchResults() {
        val query = _state.value.searchQuery
        if (query.isBlank()) {
            _state.update { it.copy(searchResults = emptyList()) }
            return
        }
        val results = withContext(Dispatchers.IO) {
            conversationsRepository.searchConversations(query)
        }
        if (_state.value.searchQuery == query) {
            _state.update { it.copy(searchResults = results) }
        }
    }

    fun clearHistory() {
        pendingAction = null
        if (_state.value.isGenerating) stopGeneration()
        _state.update { it.copy(error = null, pendingAttachments = emptyList(), searchQuery = "", searchResults = emptyList()) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { conversationsRepository.clearAll() }
            val conversation = withContext(Dispatchers.IO) {
                conversationsRepository.ensureActiveConversation()
            }
            openConversation(conversation.id)
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun attachUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val attachment = withContext(Dispatchers.IO) { readAttachment(uri) }
                _state.update {
                    it.copy(pendingAttachments = it.pendingAttachments + attachment, error = null)
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(error = e.localizedMessage ?: "फ़ाइल attach नहीं हो सकी।")
                }
            }
        }
    }

    fun removeAttachment(index: Int) {
        _state.update { state ->
            state.copy(
                pendingAttachments = state.pendingAttachments.filterIndexed { i, _ -> i != index }
            )
        }
    }

    private fun readAttachment(uri: Uri): AiAttachment {
        val resolver = getApplication<Application>().contentResolver
        val mime = resolver.getType(uri)?.takeIf { it.isNotBlank() }
            ?: guessMime(uri.toString())
        if (!mime.startsWith("image/") && mime != "application/pdf") {
            throw Exception("सिर्फ Image या PDF फ़ाइल attach की जा सकती है।")
        }
        val name = queryDisplayName(uri) ?: "attachment"
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw Exception("फ़ाइल पढ़ी नहीं जा सकी।")
        if (bytes.isEmpty()) throw Exception("फ़ाइल खाली है।")
        if (bytes.size > MAX_ATTACHMENT_BYTES) {
            throw Exception("फ़ाइल बहुत बड़ी है (अधिकतम 8 MB)। छोटी फ़ाइल चुनें।")
        }
        val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return AiAttachment(name = name, mimeType = mime, base64 = base64)
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            val resolver = getApplication<Application>().contentResolver
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun guessMime(uriString: String): String {
        val extension = uriString.substringAfterLast('.', "").substringBefore('?').lowercase(Locale.US)
        val fromMap = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        return fromMap ?: when (extension) {
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> "application/octet-stream"
        }
    }

    fun sendMessage(userPrompt: String, onReply: (String) -> Unit = {}) {
        val prompt = userPrompt.trim()
        if (prompt.isBlank() || _state.value.isGenerating) return
        val attachments = _state.value.pendingAttachments
        _state.update { it.copy(pendingAttachments = emptyList(), error = null) }

        viewModelScope.launch {
            val conversationId = ensureActiveConversationId()
            try {
                if (handlePendingConfirmation(conversationId, prompt, onReply)) return@launch

                val routed = RequestRouter.extractProviderDirective(prompt)
                val providerOverride = routed.provider
                val effectivePrompt = routed.cleanedPrompt.ifBlank { prompt }

                val savedPreference = withContext(Dispatchers.IO) {
                    try {
                        MemoryHelper.autoSavePreference(db.memoryDao(), prompt)
                    } catch (e: Exception) {
                        null
                    }
                }
                val prefix = if (savedPreference != null) "याद रख लिया! " else ""

                val savedUserText = if (attachments.isNotEmpty()) {
                    prompt + "\n\n" + attachments.joinToString("\n") { "[संलग्न: ${it.name}]" }
                } else {
                    prompt
                }
                withContext(Dispatchers.IO) {
                    conversationsRepository.appendMessage(conversationId, "user", savedUserText)
                }

                // Phone/device commands only run when the user did not explicitly ask a provider.
                if (providerOverride == null) {
                    val outcome = withContext(Dispatchers.IO) {
                        try {
                            processor.handle(effectivePrompt)
                        } catch (e: Exception) {
                            null
                        }
                    }
                    when (outcome) {
                        is CommandOutcome.Confirm -> {
                            pendingAction = outcome.action
                            val reply = prefix + outcome.prompt
                            withContext(Dispatchers.IO) {
                                conversationsRepository.appendMessage(conversationId, "assistant", reply, "Phone Commands")
                            }
                            onReply(reply)
                            return@launch
                        }
                        is CommandOutcome.Reply -> {
                            val reply = prefix + outcome.text
                            withContext(Dispatchers.IO) {
                                conversationsRepository.appendMessage(conversationId, "assistant", reply, "Phone Commands")
                            }
                            onReply(reply)
                            return@launch
                        }
                        null -> Unit
                    }
                }

                if (!processor.isOnline()) {
                    val reply = prefix + OfflineResponder.respond(effectivePrompt)
                    withContext(Dispatchers.IO) {
                        conversationsRepository.appendMessage(conversationId, "assistant", reply, "Offline Mode")
                    }
                    onReply(reply)
                    return@launch
                }

                launchGeneration(
                    conversationId = conversationId,
                    prompt = effectivePrompt,
                    providerOverride = providerOverride,
                    attachments = attachments,
                    prefix = prefix,
                    onReply = onReply
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.localizedMessage ?: "अज्ञात त्रुटि हुई।"
                val reply = "माफ़ कीजिए, कुछ गड़बड़ हो गई: $message"
                _state.update { it.copy(error = message) }
                try {
                    withContext(NonCancellable + Dispatchers.IO) {
                        conversationsRepository.appendMessage(conversationId, "assistant", reply)
                    }
                } catch (ignored: Exception) {
                    // Persistence is best-effort.
                }
                onReply(reply)
            }
        }
    }

    private suspend fun handlePendingConfirmation(
        conversationId: Long,
        prompt: String,
        onReply: (String) -> Unit
    ): Boolean {
        val pending = pendingAction ?: return false
        val n = prompt.lowercase(Locale("hi", "IN"))
        val noWords = listOf("नहीं", "नही", "मत करो", "मत कर", "रद्द", "कैंसिल", "cancel", "रहने दो", "छोड़ो", "छोडो")
        val yesWords = listOf("हाँ", "हां", "haan", "yes", "ठीक है", "ठीक", "कर दो", "करदो", "confirm", "कन्फर्म", "बिल्कुल", "जरूर", "ज़रूर")
        val isNo = noWords.any { n.contains(it) } || n.trim() == "no"
        val isYes = yesWords.any { n.contains(it) }
        if (isNo && !isYes) {
            pendingAction = null
            val reply = "ठीक है, रद्द कर दिया।"
            withContext(Dispatchers.IO) {
                conversationsRepository.appendMessage(conversationId, "user", prompt)
                conversationsRepository.appendMessage(conversationId, "assistant", reply)
            }
            onReply(reply)
            return true
        }
        if (isYes && !isNo) {
            pendingAction = null
            _state.update { it.copy(isGenerating = true, statusText = "कर रही हूँ...") }
            val result = withContext(Dispatchers.IO) {
                conversationsRepository.appendMessage(conversationId, "user", prompt)
                processor.executePending(pending)
            }
            withContext(Dispatchers.IO) {
                conversationsRepository.appendMessage(conversationId, "assistant", result)
            }
            _state.update { it.copy(isGenerating = false, statusText = "") }
            onReply(result)
            return true
        }
        // Ambiguous answer: drop pending action and treat the message as a new request.
        pendingAction = null
        return false
    }

    fun stopGeneration() {
        val partial = _state.value.streamingText.orEmpty().trim()
        activeGeneration++
        val oldJob = generateJob
        generateJob = null
        oldJob?.cancel()
        _state.update { it.copy(isGenerating = false, streamingText = null, statusText = "") }
        val conversationId = activeConversationId
        if (partial.isNotBlank() && conversationId != null) {
            viewModelScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        conversationsRepository.appendMessage(conversationId, "assistant", partial)
                    }
                } catch (ignored: Exception) {
                    // Stopped partial persistence is best-effort.
                }
            }
        }
    }

    fun regenerate() {
        if (_state.value.isGenerating) return
        val conversationId = activeConversationId ?: return
        viewModelScope.launch {
            val lastUser = withContext(Dispatchers.IO) {
                val messages = conversationsRepository.messagesOnce(conversationId)
                val user = messages.lastOrNull { it.role == "user" } ?: return@withContext null
                conversationsRepository.deleteAssistantMessagesAfter(conversationId, user.id)
                user
            } ?: return@launch
            val userText = lastUser.text.substringBefore("\n\n[संलग्न:").trim()
            if (userText.isBlank()) return@launch
            val routed = RequestRouter.extractProviderDirective(userText)
            _state.update { it.copy(error = null) }
            launchGeneration(
                conversationId = conversationId,
                prompt = routed.cleanedPrompt.ifBlank { userText },
                providerOverride = routed.provider,
                attachments = emptyList(),
                prefix = "",
                onReply = {}
            )
        }
    }

    fun editAndResend(messageId: Long, newText: String) {
        val text = newText.trim()
        if (text.isBlank() || _state.value.isGenerating) return
        val conversationId = activeConversationId ?: return
        _state.update { it.copy(error = null) }
        viewModelScope.launch {
            try {
                val routed = RequestRouter.extractProviderDirective(text)
                val effectivePrompt = routed.cleanedPrompt.ifBlank { text }
                val savedPreference = withContext(Dispatchers.IO) {
                    try {
                        MemoryHelper.autoSavePreference(db.memoryDao(), text)
                    } catch (e: Exception) {
                        null
                    }
                }
                val prefix = if (savedPreference != null) "याद रख लिया! " else ""
                withContext(Dispatchers.IO) {
                    conversationsRepository.deleteMessagesFrom(conversationId, messageId)
                    conversationsRepository.appendMessage(conversationId, "user", text)
                }
                launchGeneration(
                    conversationId = conversationId,
                    prompt = effectivePrompt,
                    providerOverride = routed.provider,
                    attachments = emptyList(),
                    prefix = prefix,
                    onReply = {}
                )
            } catch (e: Exception) {
                _state.update { it.copy(error = e.localizedMessage ?: "Message edit नहीं हो सका।") }
            }
        }
    }

    private fun launchGeneration(
        conversationId: Long,
        prompt: String,
        providerOverride: AiProvider?,
        attachments: List<AiAttachment>,
        prefix: String,
        onReply: (String) -> Unit
    ) {
        val generation = ++activeGeneration
        _state.update {
            it.copy(isGenerating = true, streamingText = "", statusText = "", error = null)
        }
        generateJob = viewModelScope.launch {
            try {
                val allMessages = withContext(Dispatchers.IO) {
                    conversationsRepository.messagesOnce(conversationId)
                }
                val historyMessages = if (allMessages.isNotEmpty() && allMessages.last().role == "user") {
                    allMessages.dropLast(1)
                } else {
                    allMessages
                }
                val history = buildHistory(historyMessages)
                val memoryContext = try {
                    withContext(Dispatchers.IO) { MemoryHelper.buildMemoryContext(db.memoryDao()) }
                } catch (e: Exception) {
                    ""
                }
                val result = router.sendMessage(
                    prompt = prompt,
                    history = history,
                    memoryContext = memoryContext,
                    attachments = attachments,
                    providerOverride = providerOverride,
                    allowWebSearch = true,
                    onStage = { stage ->
                        if (activeGeneration == generation) {
                            _state.update { it.copy(statusText = stage) }
                        }
                    },
                    onDelta = { delta ->
                        if (activeGeneration == generation) {
                            _state.update { current ->
                                current.copy(streamingText = (current.streamingText ?: "") + delta)
                            }
                        }
                    }
                )
                result.fold(
                    onSuccess = { aiReply ->
                        val reply = prefix + aiReply.text
                        val info = buildString {
                            append(aiReply.provider.label)
                            append(" • ")
                            append(aiReply.model)
                            if (aiReply.searchedWeb) append(" • Web Search")
                            if (!aiReply.searchedWeb && aiReply.webSearchError != null) {
                                append(" • Web Search उपलब्ध नहीं")
                            }
                        }
                        withContext(Dispatchers.IO) {
                            conversationsRepository.appendMessage(conversationId, "assistant", reply, info)
                        }
                        onReply(reply)
                        info
                    },
                    onFailure = { error ->
                        val message = error.localizedMessage ?: "अज्ञात त्रुटि हुई।"
                        val reply = prefix + "माफ़ कीजिए, अभी जवाब नहीं मिल सका: $message"
                        _state.update { it.copy(error = message) }
                        withContext(Dispatchers.IO) {
                            conversationsRepository.appendMessage(conversationId, "assistant", reply, "Error")
                        }
                        onReply(reply)
                        message
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.localizedMessage ?: "अज्ञात त्रुटि हुई।"
                val reply = prefix + "माफ़ कीजिए, कुछ गड़बड़ हो गई: $message"
                try {
                    withContext(NonCancellable + Dispatchers.IO) {
                        conversationsRepository.appendMessage(conversationId, "assistant", reply)
                    }
                } catch (ignored: Exception) {
                    // ignore persistence failure
                }
                onReply(reply)
            } finally {
                if (activeGeneration == generation) {
                    _state.update {
                        it.copy(isGenerating = false, streamingText = null, statusText = "")
                    }
                }
            }
        }
    }

    private fun buildHistory(messages: List<ChatMessageEntity>): List<AiTurn> {
        val turns = mutableListOf<AiTurn>()
        var totalChars = 0
        for (message in messages.takeLast(40).reversed()) {
            val text = message.text.trim()
            if (text.isBlank()) continue
            val clipped = if (text.length > 8000) text.take(8000) + "…" else text
            if (totalChars + clipped.length > 20000 && turns.isNotEmpty()) break
            turns.add(
                AiTurn(
                    role = if (message.role == "user") "user" else "assistant",
                    text = clipped
                )
            )
            totalChars += clipped.length
        }
        return turns.reversed()
    }

    private companion object {
        const val MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024
    }
}
