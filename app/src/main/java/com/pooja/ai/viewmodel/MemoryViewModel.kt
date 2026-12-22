package com.pooja.ai.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.local.MemoryEntity
import com.pooja.ai.data.repository.MemoryRepository
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MemoryViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: MemoryRepository

    var memories by mutableStateOf<List<MemoryEntity>>(emptyList())
        private set

    var searchQuery by mutableStateOf("")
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
