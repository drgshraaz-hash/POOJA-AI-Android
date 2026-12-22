package com.pooja.ai.data.repository

import com.pooja.ai.data.local.ChatMessageDao
import com.pooja.ai.data.local.ChatMessageEntity
import com.pooja.ai.data.local.MemoryDao
import com.pooja.ai.data.local.MemoryEntity
import kotlinx.coroutines.flow.Flow

class MemoryRepository(private val memoryDao: MemoryDao) {
    val allMemories: Flow<List<MemoryEntity>> = memoryDao.getAllMemories()

    suspend fun saveMemory(category: String, title: String, content: String) {
        val memory = MemoryEntity(category = category, title = title, content = content)
        memoryDao.insertMemory(memory)
    }

    suspend fun getAllOnce(): List<MemoryEntity> = memoryDao.getAllMemoriesOnce()

    suspend fun updateMemory(memory: MemoryEntity) {
        memoryDao.updateMemory(memory)
    }

    suspend fun searchMemories(query: String): List<MemoryEntity> {
        return memoryDao.searchMemories(query)
    }

    suspend fun deleteMemory(memory: MemoryEntity) {
        memoryDao.deleteMemory(memory)
    }

    fun getByCategory(category: String): Flow<List<MemoryEntity>> {
        return memoryDao.getMemoriesByCategory(category)
    }

    suspend fun clearAllMemories() {
        memoryDao.clearAllMemories()
    }
}

class ChatHistoryRepository(private val chatDao: ChatMessageDao) {
    val allMessages: Flow<List<ChatMessageEntity>> = chatDao.getAllMessages()

    suspend fun getAllOnce(): List<ChatMessageEntity> = chatDao.getAllMessagesOnce()

    suspend fun save(role: String, text: String) {
        chatDao.insertMessage(ChatMessageEntity(role = role, text = text))
    }

    suspend fun clearAll() {
        chatDao.clearAllMessages()
    }
}
