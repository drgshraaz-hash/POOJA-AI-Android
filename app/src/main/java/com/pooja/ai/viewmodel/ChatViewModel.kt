package com.pooja.ai.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.assistant.CommandOutcome
import com.pooja.ai.assistant.MemoryHelper
import com.pooja.ai.assistant.OfflineResponder
import com.pooja.ai.assistant.PendingAction
import com.pooja.ai.assistant.PhoneCommandProcessor
import com.pooja.ai.assistant.RequestRouter
import com.pooja.ai.data.attachment.AttachmentProcessor
import com.pooja.ai.data.attachment.AttachmentRules
import com.pooja.ai.data.local.ChatMessageEntity
import com.pooja.ai.data.local.ConversationEntity
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.localai.LocalAiManager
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
    val isSending: Boolean = false,
    val isProcessingAttachment: Boolean = false,
    val attachmentStatus: String = "",
    val streamingText: String? = null,
    val statusText: String = "",
    val error: String? = null,
    val pendingAttachments: List<AiAttachment> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<ConversationEntity> = emptyList(),
    val activeProvider: AiProvider = AiProvider.GEMINI,
    val personality: Personality = Personality.SWEET_CARING
) {
    val attachmentsSupported: Boolean
        get() = AttachmentRules.supportsAttachments(activeProvider)

    val isBusy: Boolean
        get() = isGenerating || isSending || isProcessingAttachment
}

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)
    private val db = PoojaDatabase.getDatabase(application)
    private val conversationsRepository = ConversationRepository(db, settingsRepository)
    private val localAiManager = LocalAiManager(application)
    private val router = SmartAiRouter(settingsRepository, localAiManager = localAiManager)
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
    private var attachmentJob: Job? = null
    private var activeConversationId: Long? = null
    private var activeGeneration = 0
    /** In-memory attachments for recent user messages so Regenerate/Edit never silently drops images. */
    private val lastSubmittedAttachments = LinkedHashMap<Long, List<AiAttachment>>()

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

    private fun shouldUseLocalRouterOffline(): Boolean {
        val provider = settingsRepository.getProvider()
        if (settingsRepository.isLocalAiOnly() || provider == AiProvider.LOCAL) return true
        if (provider == AiProvider.AUTO && settingsRepository.isPreferLocalAi()) {
            return try {
                localAiManager.status().ready
            } catch (e: Exception) {
                false
            }
        }
        return false
    }

    private fun openConversation(id: Long) {
        activeConversationId = id
        attachmentJob?.cancel()
        attachmentJob = null
        _state.update {
            it.copy(
                activeConversationId = id,
                messages = emptyList(),
                error = null,
                pendingAttachments = emptyList(),
                isProcessingAttachment = false,
                attachmentStatus = "",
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
        attachmentJob?.cancel()
        attachmentJob = null
        lastSubmittedAttachments.clear()
        _state.update {
            it.copy(
                error = null,
                pendingAttachments = emptyList(),
                isProcessingAttachment = false,
                attachmentStatus = "",
                searchQuery = "",
                searchResults = emptyList()
            )
        }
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

    fun reportError(message: String) {
        _state.update { it.copy(error = message) }
    }

    private fun geminiAttachmentConfigError(): String? {
        val key = settingsRepository.getApiKey(AiProvider.GEMINI).trim()
        val model = settingsRepository.getModel(AiProvider.GEMINI).trim()
        return if (key.isBlank() || model.isBlank()) {
            "Image/PDF भेजने के लिए Settings में Gemini API Key और Model सेव करना ज़रूरी है। " +
                "Attachment अभी सुरक्षित है — Gemini सेट करके दोबारा Send करें।"
        } else {
            null
        }
    }

    fun attachUri(uri: Uri) = attachUris(listOf(uri))

    fun attachUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val snapshot = _state.value
        if (snapshot.isGenerating || snapshot.isSending) {
            _state.update { it.copy(error = "जवाब आने तक नया attachment न जोड़ें।") }
            return
        }
        if (snapshot.isProcessingAttachment) {
            _state.update { it.copy(error = "पिछला attachment अभी तैयार हो रहा है — पूरा होने दें।") }
            return
        }
        AttachmentRules.providerAttachmentError(snapshot.activeProvider)?.let { error ->
            _state.update { it.copy(error = error) }
            return
        }
        AttachmentRules.countError(snapshot.pendingAttachments.size, uris.size)?.let { error ->
            _state.update { it.copy(error = error) }
            return
        }
        val conversationId = activeConversationId
        _state.update {
            it.copy(isProcessingAttachment = true, attachmentStatus = "फ़ाइल पढ़ी जा रही है...", error = null)
        }
        attachmentJob?.cancel()
        attachmentJob = viewModelScope.launch {
            val added = mutableListOf<AiAttachment>()
            val failures = mutableListOf<String>()
            try {
                uris.forEachIndexed { index, uri ->
                    _state.update {
                        it.copy(attachmentStatus = "फ़ाइल ${index + 1}/${uris.size} तैयार हो रही है...")
                    }
                    try {
                        val attachment = withContext(Dispatchers.IO) {
                            AttachmentProcessor.read(getApplication(), uri)
                        }
                        added += attachment
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failures += (e.localizedMessage ?: "फ़ाइल attach नहीं हो सकी।")
                    }
                }
            } finally {
                if (activeConversationId == conversationId) {
                    _state.update { current ->
                        val combined = (current.pendingAttachments + added)
                            .take(AttachmentRules.MAX_ATTACHMENTS)
                        current.copy(
                            pendingAttachments = combined,
                            isProcessingAttachment = false,
                            attachmentStatus = "",
                            error = failures.takeIf { it.isNotEmpty() }?.joinToString("\n")
                        )
                    }
                }
            }
        }
    }

    fun replaceAttachment(index: Int, uri: Uri) {
        val snapshot = _state.value
        if (snapshot.isGenerating || snapshot.isSending) {
            _state.update { it.copy(error = "जवाब आने तक attachment न बदलें।") }
            return
        }
        if (snapshot.isProcessingAttachment) {
            _state.update { it.copy(error = "पिछला attachment अभी तैयार हो रहा है — पूरा होने दें।") }
            return
        }
        if (index !in snapshot.pendingAttachments.indices) return
        AttachmentRules.providerAttachmentError(snapshot.activeProvider)?.let { error ->
            _state.update { it.copy(error = error) }
            return
        }
        val conversationId = activeConversationId
        _state.update {
            it.copy(isProcessingAttachment = true, attachmentStatus = "नई फ़ाइल तैयार हो रही है...", error = null)
        }
        attachmentJob?.cancel()
        attachmentJob = viewModelScope.launch {
            try {
                val attachment = withContext(Dispatchers.IO) {
                    AttachmentProcessor.read(getApplication(), uri)
                }
                if (activeConversationId == conversationId) {
                    _state.update { current ->
                        if (index in current.pendingAttachments.indices) {
                            val updated = current.pendingAttachments.toMutableList()
                            updated[index] = attachment
                            current.copy(pendingAttachments = updated, error = null)
                        } else {
                            current
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeConversationId == conversationId) {
                    _state.update {
                        it.copy(error = e.localizedMessage ?: "नई फ़ाइल attach नहीं हो सकी। पुरानी attachment बनी रहेगी।")
                    }
                }
            } finally {
                if (activeConversationId == conversationId) {
                    _state.update {
                        it.copy(isProcessingAttachment = false, attachmentStatus = "")
                    }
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

    private fun rememberSubmittedAttachments(messageId: Long, attachments: List<AiAttachment>) {
        if (attachments.isEmpty()) return
        lastSubmittedAttachments[messageId] = attachments
        while (lastSubmittedAttachments.size > 20) {
            val oldest = lastSubmittedAttachments.keys.firstOrNull() ?: break
            lastSubmittedAttachments.remove(oldest)
        }
    }

    fun sendMessage(userPrompt: String, onReply: (String) -> Unit = {}): Boolean {
        val prompt = userPrompt.trim()
        val snapshot = _state.value
        if (snapshot.isGenerating || snapshot.isSending || snapshot.isProcessingAttachment) return false
        val attachments = snapshot.pendingAttachments
        if (prompt.isBlank() && attachments.isEmpty()) return false

        if (attachments.isNotEmpty()) {
            AttachmentRules.providerAttachmentError(snapshot.activeProvider)?.let { error ->
                _state.update { it.copy(error = error) }
                return false
            }
            if (attachments.size > AttachmentRules.MAX_ATTACHMENTS) {
                _state.update {
                    it.copy(error = "एक संदेश में अधिकतम ${AttachmentRules.MAX_ATTACHMENTS} attachments भेजे जा सकते हैं।")
                }
                return false
            }
            geminiAttachmentConfigError()?.let { error ->
                _state.update { it.copy(error = error) }
                return false
            }
            if (!processor.isOnline()) {
                _state.update {
                    it.copy(error = "इंटरनेट ऑफ़लाइन है — image/PDF अपलोड नहीं हो सकी। इंटरनेट चालू करके दोबारा भेजें।")
                }
                return false
            }
        }

        // Synchronous submission lock: a second tap before the coroutine starts is ignored.
        _state.update {
            it.copy(
                isSending = true,
                pendingAttachments = emptyList(),
                error = null,
                attachmentStatus = "",
                statusText = if (attachments.isNotEmpty()) "Image/PDF AI को भेजी जा रही है..." else ""
            )
        }

        viewModelScope.launch {
            try {
                val conversationId = ensureActiveConversationId()

                if (attachments.isEmpty() &&
                    handlePendingConfirmation(conversationId, prompt, onReply)
                ) return@launch

                val routed = RequestRouter.extractProviderDirective(prompt)
                val providerOverride = routed.provider
                val cleanedPrompt = routed.cleanedPrompt.ifBlank { prompt }
                // Image-only (or PDF-only) messages still send a real image-grounded request.
                val effectivePrompt = if (cleanedPrompt.isBlank() && attachments.isNotEmpty()) {
                    AttachmentRules.defaultPromptForAttachments(attachments)
                } else {
                    cleanedPrompt
                }

                val savedPreference = if (prompt.isNotBlank()) {
                    withContext(Dispatchers.IO) {
                        try {
                            MemoryHelper.autoSavePreference(db.memoryDao(), prompt)
                        } catch (e: Exception) {
                            null
                        }
                    }
                } else {
                    null
                }
                val prefix = if (savedPreference != null) "याद रख लिया! " else ""

                val savedUserText = AttachmentRules.buildStoredUserText(prompt, attachments)
                if (savedUserText.isBlank()) {
                    _state.update { it.copy(isSending = false, pendingAttachments = attachments) }
                    return@launch
                }
                val userMessageId = withContext(Dispatchers.IO) {
                    conversationsRepository.appendMessage(conversationId, "user", savedUserText)
                }
                rememberSubmittedAttachments(userMessageId, attachments)

                // Phone/device commands must not swallow a message that carries an attachment.
                if (attachments.isEmpty() && providerOverride == null) {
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
                    if (attachments.isNotEmpty()) {
                        val reply = prefix + "इंटरनेट ऑफ़लाइन हो गया, इसलिए image/PDF अपलोड नहीं हो सकी। " +
                            "इंटरनेट चालू करके दोबारा भेजें।"
                        lastSubmittedAttachments.remove(userMessageId)
                        _state.update {
                            it.copy(error = reply, pendingAttachments = attachments)
                        }
                        withContext(Dispatchers.IO) {
                            // Remove the unsent user message so retrying does not duplicate it.
                            conversationsRepository.deleteMessagesFrom(conversationId, userMessageId)
                            conversationsRepository.appendMessage(conversationId, "assistant", reply, "Error")
                        }
                        onReply(reply)
                        return@launch
                    }
                    if (!shouldUseLocalRouterOffline()) {
                        val reply = prefix + OfflineResponder.respond(effectivePrompt)
                        withContext(Dispatchers.IO) {
                            conversationsRepository.appendMessage(conversationId, "assistant", reply, "Offline Mode")
                        }
                        onReply(reply)
                        return@launch
                    }
                    // DREAM Personal AI (on-device) is available/selected — route to
                    // the local engine even though network is offline.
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
                _state.update { current ->
                    current.copy(
                        error = message,
                        pendingAttachments = if (attachments.isNotEmpty() &&
                            current.pendingAttachments.isEmpty()
                        ) attachments else current.pendingAttachments
                    )
                }
                try {
                    val conversationId = activeConversationId
                    if (conversationId != null) {
                        withContext(NonCancellable + Dispatchers.IO) {
                            conversationsRepository.appendMessage(conversationId, "assistant", reply)
                        }
                    }
                } catch (ignored: Exception) {
                    // Persistence is best-effort.
                }
                onReply(reply)
            } finally {
                _state.update { it.copy(isSending = false) }
            }
        }
        return true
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
        // Abort llama.cpp generation on its native thread before cancelling the job.
        try { localAiManager.cancel() } catch (ignored: Exception) {}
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
        val snapshot = _state.value
        if (snapshot.isGenerating || snapshot.isSending || snapshot.isProcessingAttachment) return
        val conversationId = activeConversationId ?: return
        viewModelScope.launch {
            val lastUser = withContext(Dispatchers.IO) {
                conversationsRepository.messagesOnce(conversationId).lastOrNull { it.role == "user" }
            } ?: return@launch

            val hasMarkers = AttachmentRules.hasAttachmentMarkers(lastUser.text)
            val storedAttachments = lastSubmittedAttachments[lastUser.id].orEmpty()
            if (hasMarkers && storedAttachments.isEmpty()) {
                // Never silently resend an image/PDF question as text-only.
                _state.update {
                    it.copy(
                        error = "इस संदेश के image/PDF अब memory में नहीं हैं। बिना image दोबारा भेजे नहीं जाएगा — " +
                            "कृपया image/PDF फिर से attach करके भेजें।"
                    )
                }
                return@launch
            }
            if (storedAttachments.isNotEmpty()) {
                AttachmentRules.providerAttachmentError(snapshot.activeProvider)?.let { error ->
                    _state.update { it.copy(error = error) }
                    return@launch
                }
                geminiAttachmentConfigError()?.let { error ->
                    _state.update { it.copy(error = error) }
                    return@launch
                }
                if (!processor.isOnline()) {
                    _state.update {
                        it.copy(error = "इंटरनेट ऑफ़लाइन है — image/PDF दोबारा अपलोड नहीं हो सकी। कनेक्ट होने पर फिर कोशिश करें।")
                    }
                    return@launch
                }
            }

            val userText = AttachmentRules.userPromptFromStored(lastUser.text)
            val routed = RequestRouter.extractProviderDirective(userText)
            val prompt = when {
                routed.cleanedPrompt.isNotBlank() -> routed.cleanedPrompt
                storedAttachments.isNotEmpty() -> AttachmentRules.defaultPromptForAttachments(storedAttachments)
                userText.isNotBlank() -> userText
                else -> return@launch
            }
            withContext(Dispatchers.IO) {
                conversationsRepository.deleteAssistantMessagesAfter(conversationId, lastUser.id)
            }
            _state.update { it.copy(error = null) }
            launchGeneration(
                conversationId = conversationId,
                prompt = prompt,
                providerOverride = routed.provider,
                attachments = storedAttachments,
                prefix = "",
                onReply = {}
            )
        }
    }

    fun editAndResend(messageId: Long, newText: String) {
        val text = newText.trim()
        val snapshot = _state.value
        if (snapshot.isGenerating || snapshot.isSending || snapshot.isProcessingAttachment) return
        val conversationId = activeConversationId ?: return
        _state.update { it.copy(error = null) }
        viewModelScope.launch {
            try {
                val original = withContext(Dispatchers.IO) {
                    conversationsRepository.messagesOnce(conversationId).firstOrNull { it.id == messageId }
                }
                val hasMarkers = original?.text?.let { AttachmentRules.hasAttachmentMarkers(it) } ?: false
                val attachments = lastSubmittedAttachments[messageId].orEmpty()
                if (hasMarkers && attachments.isEmpty()) {
                    // Refuse instead of silently turning an image question into a text-only resend.
                    _state.update {
                        it.copy(
                            error = "इस संदेश के image/PDF अब memory में नहीं हैं। बिना image edit/resend नहीं होगा — " +
                                "कृपया image/PDF फिर से attach करके भेजें।"
                        )
                    }
                    return@launch
                }
                if (attachments.isNotEmpty()) {
                    AttachmentRules.providerAttachmentError(snapshot.activeProvider)?.let { error ->
                        _state.update { it.copy(error = error) }
                        return@launch
                    }
                    geminiAttachmentConfigError()?.let { error ->
                        _state.update { it.copy(error = error) }
                        return@launch
                    }
                    if (!processor.isOnline()) {
                        _state.update {
                            it.copy(error = "इंटरनेट ऑफ़लाइन है — image/PDF edit करके भेजी नहीं जा सकी। कनेक्ट होने पर फिर कोशिश करें।")
                        }
                        return@launch
                    }
                }
                if (text.isBlank() && attachments.isEmpty()) return@launch
                val routed = RequestRouter.extractProviderDirective(text)
                val effectivePrompt = if (routed.cleanedPrompt.isBlank() && attachments.isNotEmpty()) {
                    AttachmentRules.defaultPromptForAttachments(attachments)
                } else {
                    routed.cleanedPrompt.ifBlank { text }
                }
                val savedPreference = if (text.isNotBlank()) {
                    withContext(Dispatchers.IO) {
                        try {
                            MemoryHelper.autoSavePreference(db.memoryDao(), text)
                        } catch (e: Exception) {
                            null
                        }
                    }
                } else {
                    null
                }
                val prefix = if (savedPreference != null) "याद रख लिया! " else ""
                val storedUserText = AttachmentRules.buildStoredUserText(text, attachments)
                if (storedUserText.isBlank()) return@launch
                val newMessageId = withContext(Dispatchers.IO) {
                    conversationsRepository.deleteMessagesFrom(conversationId, messageId)
                    conversationsRepository.appendMessage(conversationId, "user", storedUserText)
                }
                lastSubmittedAttachments.remove(messageId)
                rememberSubmittedAttachments(newMessageId, attachments)
                launchGeneration(
                    conversationId = conversationId,
                    prompt = effectivePrompt,
                    providerOverride = routed.provider,
                    attachments = attachments,
                    prefix = prefix,
                    onReply = {}
                )
            } catch (e: CancellationException) {
                throw e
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
        val initialStatus = if (attachments.isNotEmpty()) "Image/PDF AI को भेजी जा रही है..." else ""
        _state.update {
            it.copy(isGenerating = true, streamingText = "", statusText = initialStatus, error = null)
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
                        _state.update { current ->
                            current.copy(
                                error = message,
                                // Failed image/PDF uploads are restored so the user can retry;
                                // never leave an attachment message silently downgraded to text.
                                pendingAttachments = if (attachments.isNotEmpty() &&
                                    current.pendingAttachments.isEmpty()
                                ) attachments else current.pendingAttachments
                            )
                        }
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
                _state.update { current ->
                    current.copy(
                        error = message,
                        pendingAttachments = if (attachments.isNotEmpty() &&
                            current.pendingAttachments.isEmpty()
                        ) attachments else current.pendingAttachments
                    )
                }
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


    override fun onCleared() {
        try { localAiManager.cancel() } catch (ignored: Exception) {}
        try { localAiManager.close() } catch (ignored: Exception) {}
        super.onCleared()
    }

}
