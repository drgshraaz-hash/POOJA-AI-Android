package com.pooja.ai.viewmodel

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.local.MemoryEntity
import com.pooja.ai.data.repository.MemoryBackupCodec
import com.pooja.ai.data.repository.MemoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MemoryViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: MemoryRepository
    private val dao = PoojaDatabase.getDatabase(application).memoryDao()
    private val appContext = application.applicationContext

    var memories by mutableStateOf<List<MemoryEntity>>(emptyList())
        private set

    var searchQuery by mutableStateOf("")
        private set

    var backupFeedback by mutableStateOf("")
        private set

    init {
        val dao = PoojaDatabase.getDatabase(application).memoryDao()
        repository = MemoryRepository(dao)
        viewModelScope.launch {
            repository.allMemories.collectLatest { list ->
                if (searchQuery.isBlank()) {
                    memories = list
                }
            }
        }
    }

    fun addMemory(category: String, title: String, content: String) {
        if (title.isBlank() || content.isBlank()) return
        viewModelScope.launch {
            repository.saveMemory(category, title, content)
        }
    }

    fun updateMemory(memory: MemoryEntity) {
        viewModelScope.launch {
            repository.updateMemory(memory)
            if (searchQuery.isNotBlank()) {
                memories = repository.searchMemories(searchQuery)
            }
        }
    }

    fun deleteMemory(memory: MemoryEntity) {
        viewModelScope.launch {
            repository.deleteMemory(memory)
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            repository.clearAllMemories()
        }
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch {
            try {
                val memories = withContext(Dispatchers.IO) { dao.getAllMemoriesOnce() }
                val json = MemoryBackupCodec.encode(memories)
                val ok = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(json.toByteArray(Charsets.UTF_8))
                        output.flush()
                        true
                    } ?: false
                }
                backupFeedback = if (ok) {
                    "${memories.size} यादों का backup export हो गया (JSON, version ${MemoryBackupCodec.VERSION})।"
                } else {
                    "Backup फ़ाइल नहीं लिखी जा सकी।"
                }
            } catch (e: Exception) {
                backupFeedback = "Backup export विफल: ${e.localizedMessage ?: "file write error"}"
            }
        }
    }

    fun importBackup(uri: Uri, replaceExisting: Boolean) {
        viewModelScope.launch {
            try {
                val json = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: throw IllegalStateException("Backup फ़ाइल नहीं खुल सकी।")
                }
                val decoded = MemoryBackupCodec.decode(json)
                decoded.fold(
                    onSuccess = { items ->
                        val summary = withContext(Dispatchers.IO) {
                            if (replaceExisting) {
                                dao.clearAllMemories()
                                items.forEach { item ->
                                    dao.insertMemory(
                                        MemoryEntity(
                                            category = item.category,
                                            title = item.title,
                                            content = item.content,
                                            timestamp = item.timestamp
                                        )
                                    )
                                }
                                "Restore (Replace): ${items.size} यादें वापस आ गईं (पुरानी सभी यादें बदल दी गईं)।"
                            } else {
                                val existing = dao.getAllMemoriesOnce()
                                val toAdd = MemoryBackupCodec.merge(existing, items)
                                val duplicates = items.size - toAdd.size
                                toAdd.forEach { item ->
                                    dao.insertMemory(
                                        MemoryEntity(
                                            category = item.category,
                                            title = item.title,
                                            content = item.content,
                                            timestamp = item.timestamp
                                        )
                                    )
                                }
                                "Restore (Merge): ${toAdd.size} नई यादें जोड़ी गईं" +
                                    if (duplicates > 0) ", $duplicates duplicate छोड़े गए।" else "।"
                            }
                        }
                        backupFeedback = summary
                    },
                    onFailure = { error ->
                        backupFeedback = "Restore विफल: ${error.localizedMessage ?: "invalid backup"}"
                    }
                )
            } catch (e: Exception) {
                backupFeedback = "Backup import विफल: ${e.localizedMessage ?: "file read error"}"
            } finally {
                if (searchQuery.isNotBlank()) {
                    memories = withContext(Dispatchers.IO) { repository.searchMemories(searchQuery) }
                }
            }
        }
    }

    fun clearBackupFeedback() {
        backupFeedback = ""
    }

    fun updateSearchQuery(query: String) {
        searchQuery = query
        if (query.isBlank()) {
            viewModelScope.launch {
                memories = repository.getAllOnce()
            }
        } else {
            viewModelScope.launch {
                memories = repository.searchMemories(query)
            }
        }
    }
}
