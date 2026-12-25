package com.pooja.ai.data.repository

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pooja.ai.data.local.MemoryEntity

/** Versioned, portable long-term memory backup item. */
data class MemoryBackupItem(
    val category: String,
    val title: String,
    val content: String,
    val timestamp: Long
)

/**
 * Pure JSON codec for long-term memory export/import.
 * Uses Gson (no Android framework API) so JVM unit tests cover validation,
 * duplicate detection and merge behavior directly.
 */
object MemoryBackupCodec {
    const val FORMAT = "dream-ai-memories"
    const val VERSION = 1
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_ITEMS = 5000

    fun encode(memories: List<MemoryEntity>, exportedAt: Long = System.currentTimeMillis()): String {
        val root = JsonObject().apply {
            addProperty("format", FORMAT)
            addProperty("version", VERSION)
            addProperty("exportedAt", exportedAt)
            add("memories", JsonArray().apply {
                memories.forEach { memory ->
                    add(JsonObject().apply {
                        addProperty("category", memory.category)
                        addProperty("title", memory.title)
                        addProperty("content", memory.content)
                        addProperty("timestamp", memory.timestamp)
                    })
                }
            })
        }
        return root.toString()
    }

    fun decode(json: String): Result<List<MemoryBackupItem>> {
        if (json.isBlank()) return Result.failure(Exception("Backup फ़ाइल खाली है।"))
        if (json.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            return Result.failure(Exception("Backup फ़ाइल 2 MB से बड़ी है — यह DREAM AI memory backup नहीं लगता।"))
        }
        return try {
            val parsed = JsonParser().parse(json)
            if (!parsed.isJsonObject) {
                return Result.failure(Exception("Backup फ़ाइल valid JSON object नहीं है।"))
            }
            val root = parsed.asJsonObject
            val formatElement = root.get("format")
            val format = if (formatElement != null && formatElement.isJsonPrimitive) formatElement.asString else null
            if (format != FORMAT) {
                return Result.failure(Exception("यह DREAM AI memory backup नहीं है (format match नहीं हुआ)।"))
            }
            val versionElement = root.get("version")
            val version = if (versionElement != null && versionElement.isJsonPrimitive) versionElement.asInt else 0
            if (version != VERSION) {
                return Result.failure(Exception("Backup version $version support नहीं है (इस ऐप को version $VERSION चाहिए)।"))
            }
            val memoriesElement = root.get("memories")
            if (memoriesElement == null || !memoriesElement.isJsonArray) {
                return Result.failure(Exception("Backup में memories list नहीं मिली।"))
            }
            val array = memoriesElement.asJsonArray
            if (array.size() > MAX_ITEMS) {
                return Result.failure(Exception("Backup में ${array.size()} यादें हैं — अधिकतम $MAX_ITEMS support हैं।"))
            }
            val items = ArrayList<MemoryBackupItem>(array.size())
            var skipped = 0
            for (element in array) {
                if (!element.isJsonObject) {
                    skipped++
                    continue
                }
                val obj = element.asJsonObject
                val categoryElement = obj.get("category")
                val category = if (categoryElement != null && categoryElement.isJsonPrimitive) categoryElement.asString.trim() else ""
                val titleElement = obj.get("title")
                val title = if (titleElement != null && titleElement.isJsonPrimitive) titleElement.asString.trim() else ""
                val contentElement = obj.get("content")
                val content = if (contentElement != null && contentElement.isJsonPrimitive) contentElement.asString.trim() else ""
                val timestampElement = obj.get("timestamp")
                val timestamp = try {
                    if (timestampElement != null && timestampElement.isJsonPrimitive) timestampElement.asLong else 0L
                } catch (e: Exception) {
                    0L
                }
                if (title.isBlank() || content.isBlank()) {
                    skipped++
                    continue
                }
                items.add(
                    MemoryBackupItem(
                        category = category.ifBlank { "Personal" }.take(64),
                        title = title.take(200),
                        content = content.take(4000),
                        timestamp = timestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
                    )
                )
            }
            if (items.isEmpty()) {
                Result.failure(Exception("Backup में कोई valid याद नहीं मिली।" + if (skipped > 0) " ($skipped invalid entries छोड़े गए)" else ""))
            } else {
                Result.success(items)
            }
        } catch (e: Exception) {
            Result.failure(Exception("Backup JSON पढ़ी नहीं जा सकी: ${e.localizedMessage ?: "invalid JSON"}"))
        }
    }

    private fun dedupeKey(category: String, title: String, content: String): String =
        "${category.trim().lowercase()}\u0001${title.trim().lowercase()}\u0001${content.trim().lowercase()}"

    /** Existing + incoming without duplicate (category,title,content). Incoming wins on same key. */
    fun merge(existing: List<MemoryEntity>, incoming: List<MemoryBackupItem>): List<MemoryBackupItem> {
        val existingKeys = existing.map {
            dedupeKey(it.category, it.title, it.content)
        }.toMutableSet()
        val result = ArrayList<MemoryBackupItem>()
        for (item in incoming) {
            val key = dedupeKey(item.category, item.title, item.content)
            if (existingKeys.add(key)) {
                result.add(item)
            }
        }
        return result
    }

    fun countSkippedDuplicates(existing: List<MemoryEntity>, incoming: List<MemoryBackupItem>): Int =
        incoming.size - merge(existing, incoming).size
}
