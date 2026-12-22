package com.pooja.ai.assistant

import com.pooja.ai.data.local.MemoryDao
import com.pooja.ai.data.local.MemoryEntity

object MemoryHelper {

    /** Extracts content from explicit memory directives such as "याद रखो कि ...". */
    fun extractExplicitMemory(raw: String): String? {
        val text = raw.trim()
        val lower = text.lowercase()
        val triggers = listOf(
            "याद रखो कि ", "याद रखो ", "याद रखना कि ", "याद रखना ",
            "याद कर लो कि ", "याद कर लो ", "remember that ", "remember "
        )
        for (trigger in triggers) {
            val idx = lower.indexOf(trigger)
            if (idx >= 0) {
                val content = text.substring(idx + trigger.length).trim(' ', ':', '-', '।', '.', ',')
                if (content.length >= 2) return content
            }
        }
        return null
    }

    /** Auto-detects simple explicit preference statements so Pooja remembers them. */
    fun extractAutoPreference(raw: String): Pair<String, String>? {
        val text = raw.trim().trimEnd('।', '.', '!', '?')
        val patterns = listOf(
            Regex("^(?:मेरा नाम|मेरा नाम है|my name is)\\s+(.{2,40}?)(?:\\s+है)?$", RegexOption.IGNORE_CASE),
            Regex("^(?:मुझे|मुझको)\\s+(.{2,60}?)\\s+(?:बहुत\\s+)?पसंद है$", RegexOption.IGNORE_CASE),
            Regex("^(?:मेरी पत्नी का नाम|मेरे पति का नाम|my wife's name is|my husband's name is)\\s+(.{2,40}?)(?:\\s+है)?$", RegexOption.IGNORE_CASE),
            Regex("^(?:मेरा पसंदीदा गाना|मेरा पसंदीदा फिल्म|my favourite song is|my favorite song is)\\s+(.{2,80}?)(?:\\s+है)?$", RegexOption.IGNORE_CASE)
        )
        val labels = listOf("User Name", "User Preference", "Family Name", "Favourite")
        patterns.forEachIndexed { index, regex ->
            val match = regex.find(text)
            if (match != null) {
                val value = match.groupValues.getOrNull(1)?.trim()
                if (!value.isNullOrBlank()) {
                    return Pair(labels[index], value)
                }
            }
        }
        return null
    }

    suspend fun saveExplicitMemory(memoryDao: MemoryDao, content: String): Boolean {
        val clean = content.trim()
        if (clean.length < 2) return false
        val existing = memoryDao.searchMemories(clean)
        if (existing.any { it.content.equals(clean, ignoreCase = true) }) return false
        val title = if (clean.length > 38) clean.take(38) + "…" else clean
        memoryDao.insertMemory(
            MemoryEntity(category = "Personal", title = title, content = clean)
        )
        return true
    }

    suspend fun autoSavePreference(memoryDao: MemoryDao, raw: String): MemoryEntity? {
        val pair = extractAutoPreference(raw) ?: return null
        val content = "${pair.first}: ${pair.second}"
        val existing = memoryDao.getAllMemoriesOnce()
        if (existing.any { it.content.equals(content, ignoreCase = true) }) return null
        val entity = MemoryEntity(
            category = "Preferences",
            title = pair.first,
            content = content
        )
        memoryDao.insertMemory(entity)
        return entity
    }

    suspend fun buildMemoryContext(memoryDao: MemoryDao): String {
        val memories = memoryDao.getAllMemoriesOnce()
        if (memories.isEmpty()) return ""
        return memories.take(25).joinToString("\n") { memory ->
            "- [${memory.category}] ${memory.title}: ${memory.content}"
        }
    }
}
