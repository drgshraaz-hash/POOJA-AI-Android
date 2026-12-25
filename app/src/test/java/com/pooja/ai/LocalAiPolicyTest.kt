package com.pooja.ai

import com.pooja.ai.data.localai.DeviceResourceSnapshot
import com.pooja.ai.data.localai.LlamaCppEngine
import com.pooja.ai.data.localai.LocalAiPolicy
import com.pooja.ai.data.localai.LocalAiRequest
import com.pooja.ai.data.localai.LocalPromptBuilder
import com.pooja.ai.data.repository.AiTurn
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.assistant.RequestRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LocalAiPolicyTest {

    @Test
    fun localProviderIsSelectableButNotCloudApiProvider() {
        assertTrue(AiProvider.LOCAL.isRealProvider)
        assertTrue(AiProvider.LOCAL.isLocalProvider)
        assertFalse(AiProvider.LOCAL.isKeyedProvider)
        assertTrue(AiProvider.LOCAL in AiProvider.selectableProviders)
        assertFalse(AiProvider.LOCAL in AiProvider.apiProviders)
        assertEquals(AiProvider.LOCAL, AiProvider.fromName("LOCAL"))
        assertTrue(AiProvider.GEMINI.isKeyedProvider)
        assertFalse(AiProvider.GEMINI.isLocalProvider)
    }

    @Test
    fun ggufMagicCheckOnlyAcceptsRealHeader() {
        assertTrue(LocalAiPolicy.isGgufMagic("GGUF".toByteArray()))
        assertTrue(LocalAiPolicy.isGgufMagic("GGUFxxxx".toByteArray()))
        assertFalse(LocalAiPolicy.isGgufMagic("GGML".toByteArray()))
        assertFalse(LocalAiPolicy.isGgufMagic("gguf".toByteArray()))
        assertFalse(LocalAiPolicy.isGgufMagic(ByteArray(3)))
    }

    @Test
    fun validateModelFileRejectsMissingWrongMagicAndTinyFiles() {
        val dir = createTempDir(prefix = "local-ai-test")
        try {
            val missing = File(dir, "missing.gguf")
            assertNotNull(LocalAiPolicy.validateModelFile(missing))

            val tiny = File(dir, "tiny.gguf")
            tiny.writeBytes("GGUF123".toByteArray())
            assertNotNull(LocalAiPolicy.validateModelFile(tiny))

            val wrong = File(dir, "wrong.gguf")
            wrong.writeBytes(("GGML" + "x".repeat((1024 * 1024).toInt())).toByteArray())
            assertTrue(LocalAiPolicy.validateModelFile(wrong)!!.contains("GGUF"))

            val valid = File(dir, "valid.gguf")
            valid.writeBytes(("GGUF" + "x".repeat((1024 * 1024).toInt())).toByteArray())
            assertNull(LocalAiPolicy.validateModelFile(valid))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resourceCheckRequiresRamStorageAndSizeHeadroom() {
        val size = 2L * 1024 * 1024 * 1024 // 2 GB
        val enough = DeviceResourceSnapshot(
            totalRamBytes = 8L * 1024 * 1024 * 1024,
            availableRamBytes = 5L * 1024 * 1024 * 1024,
            availableStorageBytes = 6L * 1024 * 1024 * 1024
        )
        assertTrue(LocalAiPolicy.checkResources(size, enough).ok)

        val lowRam = enough.copy(availableRamBytes = 1024L * 1024 * 1024)
        val ramResult = LocalAiPolicy.checkResources(size, lowRam)
        assertFalse(ramResult.ok)
        assertTrue(ramResult.message.contains("RAM"))

        val lowStorage = enough.copy(availableStorageBytes = size + 1024L)
        val storageResult = LocalAiPolicy.checkResources(size, lowStorage)
        assertFalse(storageResult.ok)
        assertTrue(storageResult.message.contains("storage"))

        val tooSmall = LocalAiPolicy.checkResources(1024L, enough)
        assertFalse(tooSmall.ok)
        assertFalse(LocalAiPolicy.checkResources(LocalAiPolicy.MAX_MODEL_BYTES + 1, enough).ok)
    }

    @Test
    fun downloadUrlAndShaValidationAreStrict() {
        assertNull(LocalAiPolicy.validateDownloadUrl("https://example.com/model.gguf"))
        assertNull(LocalAiPolicy.validateDownloadUrl("http://example.com/model.gguf"))
        assertNotNull(LocalAiPolicy.validateDownloadUrl(""))
        assertNotNull(LocalAiPolicy.validateDownloadUrl("file:///sdcard/model.gguf"))
        assertNotNull(LocalAiPolicy.validateDownloadUrl("ftp://example.com/model.gguf"))
        assertTrue(LocalAiPolicy.isValidSha256(""))
        assertTrue(LocalAiPolicy.isValidSha256("a".repeat(64)))
        assertFalse(LocalAiPolicy.isValidSha256("z".repeat(64)))
        assertFalse(LocalAiPolicy.isValidSha256("abc"))
    }

    @Test
    fun progressAndFormattingAreBounded() {
        assertEquals(0, LocalAiPolicy.progressPercent(0, 100))
        assertEquals(50, LocalAiPolicy.progressPercent(50, 100))
        assertEquals(100, LocalAiPolicy.progressPercent(200, 100))
        assertEquals("1 KB", LocalAiPolicy.formatBytes(1024))
        assertEquals("1.0 MB", LocalAiPolicy.formatBytes(1024L * 1024))
        assertEquals("—", LocalAiPolicy.formatBytes(-1))
    }

    @Test
    fun promptBuilderUsesChatMlWithMemoryAndHistory() {
        val prompt = LocalPromptBuilder.build(
            LocalAiRequest(
                modelPath = "/tmp/model.gguf",
                systemPrompt = "You are DREAM AI",
                prompt = "नमस्ते",
                history = listOf(AiTurn("user", "hi"), AiTurn("assistant", "hello")),
                memoryContext = "User likes chai"
            )
        )
        assertTrue(prompt.contains("<|im_start|>system\nYou are DREAM AI<|im_end|>"))
        assertTrue(prompt.contains("User likes chai"))
        assertTrue(prompt.contains("<|im_start|>user\nhi<|im_end|>"))
        assertTrue(prompt.contains("<|im_start|>assistant\nhello<|im_end|>"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n"))
    }

    @Test
    fun llamaEngineReportsUnavailableHonestlyWhenLibraryMissing() {
        val engine = LlamaCppEngine()
        assertFalse(engine.isAvailable())
        assertTrue(engine.availabilityDetail().contains("bundled नहीं"))
        engine.cancel()
        engine.close()
    }

    @Test
    fun requestRouterRecognisesLocalProviderDirective() {
        val local = RequestRouter.extractProviderDirective("local AI से पूछो कि 2+2 कितना है")
        assertEquals(AiProvider.LOCAL, local.provider)
        assertEquals("2+2 कितना है", local.cleanedPrompt)

        val localHindi = RequestRouter.extractProviderDirective("ड्रीम पर्सनल एआई से पूछो आज क्या करें")
        assertEquals(AiProvider.LOCAL, localHindi.provider)
        assertTrue(localHindi.cleanedPrompt.contains("आज क्या करें"))

        val personal = RequestRouter.extractProviderDirective("DREAM Personal AI से पूछो मौसम")
        assertEquals(AiProvider.LOCAL, personal.provider)
    }
}
