package com.pooja.ai.data.localai

import com.pooja.ai.data.repository.AiTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/** One local generation request handed to the on-device engine. */
data class LocalAiRequest(
    val modelPath: String,
    val systemPrompt: String,
    val prompt: String,
    val history: List<AiTurn>,
    val memoryContext: String,
    val maxTokens: Int = 384,
    val temperature: Float = 0.7f
)

/** Pure prompt builder for llama.cpp ChatML-style instruct models. */
object LocalPromptBuilder {
    fun build(request: LocalAiRequest): String = buildString {
        val system = request.systemPrompt.trim()
        if (system.isNotBlank()) {
            append("<|im_start|>system\n").append(system).append("<|im_end|>\n")
        }
        val memory = request.memoryContext.trim()
        if (memory.isNotBlank()) {
            append("<|im_start|>system\n")
            append("उपयोगकर्ता की सेव की गई यादें (केवल प्रासंगिक होने पर इस्तेमाल करें):\n")
            append(memory)
            append("\n<|im_end|>\n")
        }
        request.history.forEach { turn ->
            if (turn.text.isBlank()) return@forEach
            val role = if (turn.role == "user") "user" else "assistant"
            append("<|im_start|>").append(role).append('\n')
            append(turn.text.trim()).append("<|im_end|>\n")
        }
        append("<|im_start|>user\n")
        append(request.prompt.trim())
        append("<|im_end|>\n<|im_start|>assistant\n")
    }
}

/** Pluggable on-device inference engine boundary. */
interface LocalAiEngine {
    val engineId: String
    fun isAvailable(): Boolean
    fun availabilityDetail(): String
    suspend fun generate(request: LocalAiRequest, onDelta: (String) -> Unit): Result<String>
    fun cancel()
    fun close()
}

/**
 * Real llama.cpp JNI boundary.
 *
 * The Kotlin side is complete and ready for a llama.cpp Android wrapper that
 * exposes the native methods below in `libdream_llama.so`. This APK does not
 * bundle that native library (no NDK toolchain/prebuilt wrapper in this build
 * environment), so [isAvailable] honestly reports false and generation fails
 * with an explicit reason instead of returning fabricated AI text.
 */
class LlamaCppEngine : LocalAiEngine {

    override val engineId: String = "llama.cpp-jni"

    private val handle = AtomicLong(0L)
    @Volatile
    private var cancelled = false

    private val available: Boolean by lazy {
        try {
            System.loadLibrary(LIB_NAME)
            true
        } catch (t: Throwable) {
            false
        }
    }

    private val detail: String by lazy {
        if (available) {
            "llama.cpp native engine (lib$LIB_NAME.so) लोड हो गया।"
        } else {
            "llama.cpp native engine (lib$LIB_NAME.so) इस APK में bundled नहीं है। " +
                "Real on-device inference के लिए llama.cpp का Android JNI wrapper (lib$LIB_NAME.so) " +
                "arm64-v8a के लिए build/packaged होना और compatible GGUF model import होना ज़रूरी है। " +
                "तब तक DREAM Personal AI कोई नकली जवाब नहीं देगा।"
        }
    }

    override fun isAvailable(): Boolean = available

    override fun availabilityDetail(): String = detail

    override suspend fun generate(request: LocalAiRequest, onDelta: (String) -> Unit): Result<String> {
        if (!available) return Result.failure(Exception(detail))
        if (LocalAiPolicy.validateModelFile(java.io.File(request.modelPath)) != null) {
            return Result.failure(Exception(LocalAiPolicy.validateModelFile(java.io.File(request.modelPath))))
        }
        return withContext(Dispatchers.IO) {
            cancelled = false
            val prompt = LocalPromptBuilder.build(request)
            var nativeHandle = 0L
            try {
                nativeHandle = nativeCreate(request.modelPath, defaultThreads(), 2048)
                if (nativeHandle == 0L) {
                    return@withContext Result.failure(
                        Exception("Local model load नहीं हो सका: ${nativeLastError().ifBlank { "unknown llama.cpp error" }}")
                    )
                }
                handle.set(nativeHandle)
                val output = nativeGenerate(
                    nativeHandle,
                    prompt,
                    request.maxTokens.coerceIn(16, 1024),
                    request.temperature.coerceIn(0f, 2f)
                )
                if (cancelled) {
                    return@withContext Result.failure(Exception("Local AI generation रद्द कर दी गई।"))
                }
                if (output.isNullOrBlank()) {
                    return@withContext Result.failure(
                        Exception("Local model ने कोई जवाब नहीं दिया: ${nativeLastError().ifBlank { "empty output" }}")
                    )
                }
                onDelta(output)
                Result.success(output.trim())
            } catch (t: Throwable) {
                Result.failure(Exception("Local inference विफल रही: ${t.localizedMessage ?: t.javaClass.simpleName}"))
            } finally {
                handle.set(0L)
                if (nativeHandle != 0L) {
                    try { nativeFree(nativeHandle) } catch (ignored: Throwable) {}
                }
            }
        }
    }

    override fun cancel() {
        cancelled = true
        val current = handle.get()
        if (current != 0L && available) {
            try { nativeCancel(current) } catch (ignored: Throwable) {}
        }
    }

    override fun close() {
        cancel()
    }

    private fun defaultThreads(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return (cores - 1).coerceIn(2, 6)
    }

    companion object {
        private const val LIB_NAME = "dream_llama"

        // Native signatures expected from libdream_llama.so (llama.cpp JNI wrapper).
        @JvmStatic
        private external fun nativeCreate(modelPath: String, threads: Int, contextSize: Int): Long

        @JvmStatic
        private external fun nativeGenerate(
            handle: Long,
            prompt: String,
            maxTokens: Int,
            temperature: Float
        ): String?

        @JvmStatic
        private external fun nativeCancel(handle: Long)

        @JvmStatic
        private external fun nativeFree(handle: Long)

        @JvmStatic
        private external fun nativeLastError(): String
    }
}
