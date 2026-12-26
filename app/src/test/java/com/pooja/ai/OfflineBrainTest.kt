package com.pooja.ai

import com.pooja.ai.assistant.MemoryHelper
import com.pooja.ai.data.local.MemoryDao
import com.pooja.ai.data.local.MemoryEntity
import com.pooja.ai.data.localai.LocalAiManager
import com.pooja.ai.data.localai.LocalAiPolicy
import com.pooja.ai.data.localai.LocalAiRequest
import com.pooja.ai.data.localai.LocalPromptBuilder
import com.pooja.ai.data.repository.AiTurn
import com.pooja.ai.data.repository.AiRouteMode
import com.pooja.ai.data.repository.SmartRoutingPolicy
import com.pooja.ai.data.settings.AiProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineBrainTest {

    @Test
    fun routingPolicyHonorsLocalCloudAutoAndPrivacyLock() {
        // LOCAL never falls back to cloud.
        val localMode = SmartRoutingPolicy.modeFor(AiProvider.LOCAL, localAiOnly = false)
        assertEquals(AiRouteMode.LOCAL_ONLY, localMode)
        assertFalse(SmartRoutingPolicy.allowsCloud(localMode, localAiOnly = false))
        assertFalse(SmartRoutingPolicy.canFallbackToCloud(localMode, localAiOnly = false, localEmitted = false))

        // CLOUD providers stay on the selected cloud provider.
        val cloudMode = SmartRoutingPolicy.modeFor(AiProvider.GEMINI, localAiOnly = false)
        assertEquals(AiRouteMode.CLOUD_ONLY, cloudMode)
        assertTrue(SmartRoutingPolicy.allowsCloud(cloudMode, localAiOnly = false))
        assertFalse(SmartRoutingPolicy.shouldTryLocalFirst(cloudMode, preferLocal = true))

        // AUTO tries local first and falls back to cloud only before any stream.
        val autoMode = SmartRoutingPolicy.modeFor(AiProvider.AUTO, localAiOnly = false)
        assertEquals(AiRouteMode.AUTO, autoMode)
        assertTrue(SmartRoutingPolicy.shouldTryLocalFirst(autoMode, preferLocal = true))
        assertTrue(SmartRoutingPolicy.canFallbackToCloud(autoMode, localAiOnly = false, localEmitted = false))
        assertFalse(SmartRoutingPolicy.canFallbackToCloud(autoMode, localAiOnly = false, localEmitted = true))

        // Privacy lock blocks cloud + web search for every provider.
        for (provider in AiProvider.values()) {
            val locked = SmartRoutingPolicy.modeFor(provider, localAiOnly = true)
            assertEquals(AiRouteMode.LOCAL_ONLY, locked)
            assertFalse(SmartRoutingPolicy.allowsCloud(locked, localAiOnly = true))
            assertFalse(SmartRoutingPolicy.canFallbackToCloud(locked, localAiOnly = true, localEmitted = false))
        }
    }

    @Test
    fun recommendedModelsAreRealCuratedGgufsAndNeverAutoDownloaded() {
        val recommended = LocalAiManager.RECOMMENDED_MODELS
        assertTrue(recommended.size >= 3)
        assertTrue(recommended.any { it.displayName.contains("Qwen 2.5 1.5B") })
        assertTrue(recommended.any { it.displayName.contains("Qwen 3 1.7B") })
        for (model in recommended) {
            assertNull(LocalAiPolicy.validateDownloadUrl(model.url))
            assertTrue("Expected valid SHA-256 for ${model.id}", LocalAiPolicy.isValidSha256(model.sha256))
            assertEquals(64, model.sha256.length)
            assertNull(LocalAiPolicy.validateModelSize(model.sizeBytes))
            assertTrue(model.sizeBytes > 400L * 1024L * 1024L)
            assertTrue(model.url.startsWith("https://"))
            assertTrue(model.quant.isNotBlank())
        }
        // Presets are just metadata; nothing downloads them implicitly.
        val sourceFile = listOf(
            java.io.File("src/main/java/com/pooja/ai/data/localai/LocalAiManager.kt"),
            java.io.File("app/src/main/java/com/pooja/ai/data/localai/LocalAiManager.kt")
        ).firstOrNull { it.exists() } ?: error("LocalAiManager.kt not found")
        val source = sourceFile.readText()
        assertFalse(source.contains("enqueue("))
        assertFalse(source.contains("RECOMMENDED_MODELS.forEach"))
    }

    @Test
    fun localRequestCarriesTemperatureAndContextLength() {
        val request = LocalAiRequest(
            modelPath = "/tmp/model.gguf",
            systemPrompt = "system",
            prompt = "नमस्ते",
            history = listOf(AiTurn("user", "hi")),
            memoryContext = "",
            temperature = 1.2f,
            contextSize = 4096
        )
        assertEquals(1.2f, request.temperature)
        assertEquals(4096, request.contextSize)
        val prompt = LocalPromptBuilder.build(request)
        assertTrue(prompt.contains("नमस्ते"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n"))
    }

    @Test
    fun explicitMemoryIsSavedPersistsAcrossReloadAndNeverInventsUnsavedFacts() = runBlocking {
        val dao = FakeMemoryDao()
        assertNull(MemoryHelper.extractExplicitMemory("आज मौसम अच्छा है"))
        val content = MemoryHelper.extractExplicitMemory("याद रखो कि मुझे चाय पसंद है")
        assertEquals("मुझे चाय पसंद है", content)

        assertTrue(MemoryHelper.saveExplicitMemory(dao, content!!))
        // Duplicate explicit memory is not inserted twice.
        assertFalse(MemoryHelper.saveExplicitMemory(dao, content))
        assertEquals(1, dao.rows.size)

        // Auto preference saved in the same Room-backed store.
        val pref = MemoryHelper.autoSavePreference(dao, "मेरा नाम राहुल है")
        assertNotNull(pref)
        assertNull(MemoryHelper.autoSavePreference(dao, "मेरा नाम राहुल है"))

        // Simulated app restart: new reads from the same persistent store.
        val context = MemoryHelper.buildMemoryContext(dao)
        assertTrue(context.contains("मुझे चाय पसंद है"))
        assertTrue(context.contains("राहुल"))
        assertFalse(context.contains("बीच बाजार"))

        // Search hits only genuinely saved facts.
        assertEquals(1, dao.searchMemories("चाय").size)
        assertTrue(dao.searchMemories("गुप्त बात").isEmpty())
        assertFalse(MemoryHelper.buildMemoryContext(dao).contains("गुप्त बात"))
    }
}

private class FakeMemoryDao : MemoryDao {
    val rows = mutableListOf<MemoryEntity>()
    private var nextId = 1L
    private val flow = MutableStateFlow<List<MemoryEntity>>(emptyList())

    private fun publish() {
        flow.value = rows.sortedByDescending { it.timestamp }
    }

    override fun getAllMemories(): Flow<List<MemoryEntity>> = flow

    override suspend fun getAllMemoriesOnce(): List<MemoryEntity> =
        rows.sortedByDescending { it.timestamp }

    override fun getMemoriesByCategory(category: String): Flow<List<MemoryEntity>> = flow

    override suspend fun searchMemories(query: String): List<MemoryEntity> =
        rows.filter {
            it.content.contains(query, ignoreCase = true) || it.title.contains(query, ignoreCase = true)
        }.sortedByDescending { it.timestamp }

    override suspend fun insertMemory(memory: MemoryEntity) {
        val withId = if (memory.id == 0L) memory.copy(id = nextId++) else memory
        rows.removeAll { it.id == withId.id }
        rows.add(withId)
        publish()
    }

    override suspend fun updateMemory(memory: MemoryEntity) {
        insertMemory(memory)
    }

    override suspend fun deleteMemory(memory: MemoryEntity) {
        rows.removeAll { it.id == memory.id }
        publish()
    }

    override suspend fun clearAllMemories() {
        rows.clear()
        publish()
    }
}
