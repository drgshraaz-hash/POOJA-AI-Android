package com.pooja.ai.data.repository

import com.pooja.ai.data.local.ChatMessageEntity
import com.pooja.ai.data.local.ConversationEntity
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow

/** Generates a readable conversation title from the first user message. */
object ConversationTitles {
    const val DEFAULT_TITLE = "नई Chat"
    private const val MAX_LENGTH = 42

    fun fromPrompt(raw: String): String {
        val cleaned = raw
            .replace(Regex("\\[(?:संलग्न|Attached):[^\\]]*]", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return DEFAULT_TITLE
        return if (cleaned.length <= MAX_LENGTH) cleaned else cleaned.take(MAX_LENGTH - 1) + "…"
    }
}

/**
 * Single source of truth for conversations and their messages. Both the chat UI
 * and the voice assistant use this repository, so voice and text turns live in
 * the same conversation history.
 */
class ConversationRepository(
    private val db: PoojaDatabase,
    private val settings: SettingsRepository
) {
    private val conversationDao = db.conversationDao()
    private val chatDao = db.chatMessageDao()

    fun allConversations(): Flow<List<ConversationEntity>> = conversationDao.getAllConversations()

    fun messagesFor(conversationId: Long): Flow<List<ChatMessageEntity>> =
        chatDao.getMessagesForConversation(conversationId)

    suspend fun messagesOnce(conversationId: Long): List<ChatMessageEntity> =
        chatDao.getMessagesOnce(conversationId)

    suspend fun ensureActiveConversation(): ConversationEntity {
        val storedId = settings.getActiveConversationId()
        if (storedId != null) {
            val existing = conversationDao.getConversationById(storedId)
            if (existing != null) return existing
        }
        val mostRecent = conversationDao.getMostRecentConversation()
        if (mostRecent != null) {
            settings.setActiveConversationId(mostRecent.id)
            return mostRecent
        }
        return createConversation()
    }

    suspend fun createConversation(title: String = ConversationTitles.DEFAULT_TITLE): ConversationEntity {
        val now = System.currentTimeMillis()
        val entity = ConversationEntity(
            title = title.ifBlank { ConversationTitles.DEFAULT_TITLE },
            createdAt = now,
            updatedAt = now
        )
        val id = conversationDao.insertConversation(entity)
        val created = entity.copy(id = id)
        settings.setActiveConversationId(id)
        return created
    }

    suspend fun selectConversation(conversationId: Long) {
        settings.setActiveConversationId(conversationId)
    }

    suspend fun appendMessage(
        conversationId: Long,
        role: String,
        text: String,
        providerInfo: String = ""
    ): Long {
        val now = System.currentTimeMillis()
        val id = chatDao.insertMessage(
            ChatMessageEntity(
                conversationId = conversationId,
                role = role,
                text = text,
                timestamp = now,
                providerInfo = providerInfo
            )
        )
        val conversation = conversationDao.getConversationById(conversationId)
        if (conversation != null) {
            if (role == "user" && conversation.title == ConversationTitles.DEFAULT_TITLE) {
                conversationDao.updateTitle(
                    conversationId,
                    ConversationTitles.fromPrompt(text),
                    now
                )
            } else {
                conversationDao.touch(conversationId, now)
            }
        }
        return id
    }

    suspend fun renameConversation(conversationId: Long, title: String) {
        val clean = title.trim().take(60)
        if (clean.isBlank()) return
        conversationDao.updateTitle(conversationId, clean, System.currentTimeMillis())
    }

    suspend fun deleteConversation(conversationId: Long) {
        chatDao.clearForConversation(conversationId)
        val conversation = conversationDao.getConversationById(conversationId)
        if (conversation != null) conversationDao.deleteConversation(conversation)
        if (settings.getActiveConversationId() == conversationId) {
            val next = conversationDao.getMostRecentConversation()
            if (next != null) {
                settings.setActiveConversationId(next.id)
            } else {
                settings.clearActiveConversationId()
                createConversation()
            }
        }
    }

    suspend fun deleteMessagesFrom(conversationId: Long, fromMessageId: Long) {
        chatDao.deleteFrom(conversationId, fromMessageId)
    }

    suspend fun deleteAssistantMessagesAfter(conversationId: Long, afterMessageId: Long) {
        chatDao.deleteAssistantAfter(conversationId, afterMessageId)
    }

    suspend fun updateMessageText(messageId: Long, text: String) {
        chatDao.updateMessageText(messageId, text)
    }

    suspend fun searchConversations(query: String): List<ConversationEntity> {
        val clean = query.trim()
        if (clean.isBlank()) return conversationDao.getAllConversationsOnce()
        return conversationDao.searchConversations(clean)
    }

    suspend fun clearAll() {
        chatDao.clearAllMessages()
        conversationDao.clearAllConversations()
        settings.clearActiveConversationId()
        createConversation()
    }
}
