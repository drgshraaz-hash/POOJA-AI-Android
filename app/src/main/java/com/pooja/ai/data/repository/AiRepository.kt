package com.pooja.ai.data.repository

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.ApiConfig
import com.pooja.ai.data.settings.Personality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** A single conversation turn used for short-term conversation memory. */
data class AiTurn(
    val role: String, // "user" or "assistant"
    val text: String
)

/**
 * Provider-agnostic AI client supporting Google Gemini, DeepSeek and any
 * OpenAI-compatible Custom API. API keys are never logged.
 *
 * - The exact selected model is always used in requests; no silent fallback.
 * - HTTP 429 (rate limit) is retried at most once with a short delay.
 * - Gemini model list can be fetched dynamically from the official API.
 */
class AiRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun sendMessage(
        config: ApiConfig,
        personality: Personality,
        prompt: String,
        history: List<AiTurn> = emptyList(),
        memoryContext: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val validationError = validateConfig(config)
        if (validationError != null) {
            return@withContext Result.failure(Exception(validationError))
        }
        when (config.provider) {
            AiProvider.GEMINI -> callGemini(config, personality, prompt, history, memoryContext)
            AiProvider.DEEPSEEK, AiProvider.CUSTOM ->
                callOpenAiCompatible(config, personality, prompt, history, memoryContext)
        }
    }

    private fun buildSystemPrompt(personality: Personality, memoryContext: String): String {
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale("hi", "IN")).format(Date())
        val builder = StringBuilder()
        builder.append(personality.systemPrompt)
        builder.append("\n\n[जरूरी निर्देश]\n")
        builder.append("- आप एक AI साथी हैं; कभी यह दावा मत करें कि आप असली इंसान हैं।\n")
        builder.append("- पिछली बातचीत और सेव की गई यादों का उपयोग करें, एक ही बात बार-बार मत पूछें।\n")
        builder.append("- जवाब स्वाभाविक और बोलने में आसान हिंदी/हिंग्लिश में दें।\n")
        builder.append("- वर्तमान दिनांक व समय: $now\n")
        if (memoryContext.isNotBlank()) {
            builder.append("\n[उपयोगकर्ता की सेव की गई यादें और पसंद]\n")
            builder.append(memoryContext.take(4000))
            builder.append("\n")
        }
        return builder.toString()
    }

    suspend fun testConnection(config: ApiConfig): Result<String> = withContext(Dispatchers.IO) {
        val validationError = validateConfigForConnection(config)
        if (validationError != null) {
            return@withContext Result.failure(Exception(validationError))
        }
        try {
            val url = modelsUrl(config)
            val builder = Request.Builder().url(url).get()
            if (config.provider != AiProvider.GEMINI) {
                builder.header("Authorization", "Bearer ${config.apiKey}")
            }
            val (code, body) = executeWithRateLimitRetry(builder.build())
            if (code !in 200..299) {
                return@withContext Result.failure(
                    Exception(
                        friendlyHttpError(
                            code,
                            extractApiErrorMessage(body),
                            config.apiKey,
                            config.model
                        )
                    )
                )
            }
            val models = when (config.provider) {
                AiProvider.GEMINI -> parseGeminiModels(body)
                AiProvider.DEEPSEEK, AiProvider.CUSTOM -> parseOpenAiModels(body)
            }
            // Verify the selected model is actually available; never silently fall back.
            if (config.provider != AiProvider.CUSTOM &&
                config.model.isNotBlank() &&
                models.isNotEmpty() &&
                config.model !in models
            ) {
                return@withContext Result.failure(
                    Exception(
                        "Model '${config.model}' आपके API Key/Account पर उपलब्ध नहीं है। " +
                            "कृपया Settings में उपलब्ध Model चुनें।"
                    )
                )
            }
            val message = if (models.isNotEmpty()) {
                "Connected • ${models.size} models उपलब्ध"
            } else {
                "Connected"
            }
            Result.success(message)
        } catch (e: Exception) {
            Result.failure(Exception("नेटवर्क त्रुटि: API सर्वर से संपर्क नहीं हो सका। इंटरनेट कनेक्शन जाँचें।"))
        }
    }

    /** Dynamically fetch Gemini models that support generateContent for the given key. */
    suspend fun fetchGeminiModels(apiKey: String): Result<List<String>> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(Exception("Models लाने के लिए पहले Gemini API Key डालें।"))
        }
        try {
            val url = "$GEMINI_BASE/v1beta/models?pageSize=1000&key=${URLEncoder.encode(apiKey, "UTF-8")}"
            val request = Request.Builder().url(url).get().build()
            val (code, body) = executeWithRateLimitRetry(request)
            if (code !in 200..299) {
                return@withContext Result.failure(
                    Exception(friendlyHttpError(code, extractApiErrorMessage(body), apiKey, ""))
                )
            }
            val models = parseGeminiModels(body)
            if (models.isEmpty()) {
                Result.failure(Exception("Gemini API से कोई उपलब्ध Model नहीं मिला।"))
            } else {
                Result.success(models)
            }
        } catch (e: Exception) {
            Result.failure(Exception("नेटवर्क त्रुटि: Gemini Models लोड नहीं हो सके। इंटरनेट कनेक्शन जाँचें।"))
        }
    }

    private fun modelsUrl(config: ApiConfig): String = when (config.provider) {
        AiProvider.GEMINI ->
            "$GEMINI_BASE/v1beta/models?pageSize=1000&key=${URLEncoder.encode(config.apiKey, "UTF-8")}"
        AiProvider.DEEPSEEK -> "$DEEPSEEK_BASE/models"
        AiProvider.CUSTOM -> "${normalizedCustomBase(config)}/models"
    }

    private fun callGemini(
        config: ApiConfig,
        personality: Personality,
        prompt: String,
        history: List<AiTurn>,
        memoryContext: String
    ): Result<String> {
        return try {
            val url = "$GEMINI_BASE/v1beta/models/${config.model}:generateContent" +
                "?key=${URLEncoder.encode(config.apiKey, "UTF-8")}"
            val systemPrompt = buildSystemPrompt(personality, memoryContext)
            val payload = JsonObject().apply {
                add("systemInstruction", JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", systemPrompt) })
                    })
                })
                add("contents", JsonArray().apply {
                    history.forEach { turn ->
                        if (turn.text.isBlank()) return@forEach
                        add(JsonObject().apply {
                            addProperty("role", if (turn.role == "user") "user" else "model")
                            add("parts", JsonArray().apply {
                                add(JsonObject().apply { addProperty("text", turn.text) })
                            })
                        })
                    }
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        add("parts", JsonArray().apply {
                            add(JsonObject().apply { addProperty("text", prompt) })
                        })
                    })
                })
                add("generationConfig", JsonObject().apply { addProperty("temperature", 0.85) })
            }
            val request = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            val (code, body) = executeWithRateLimitRetry(request)
            if (code !in 200..299) {
                return Result.failure(
                    Exception(
                        friendlyHttpError(
                            code,
                            extractApiErrorMessage(body),
                            config.apiKey,
                            config.model
                        )
                    )
                )
            }
            val root = JsonParser().parse(body).asJsonObject
            val reply = root.getAsJsonArray("candidates")
                ?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("content")
                ?.getAsJsonArray("parts")
                ?.firstOrNull()?.asJsonObject
                ?.get("text")?.asString
            if (reply.isNullOrBlank()) {
                Result.failure(Exception("AI से कोई जवाब नहीं मिला। कृपया Model या API Key जाँचें।"))
            } else {
                Result.success(reply)
            }
        } catch (e: Exception) {
            Result.failure(Exception("नेटवर्क त्रुटि: API सर्वर से संपर्क नहीं हो सका। इंटरनेट कनेक्शन जाँचें।"))
        }
    }

    private fun callOpenAiCompatible(
        config: ApiConfig,
        personality: Personality,
        prompt: String,
        history: List<AiTurn>,
        memoryContext: String
    ): Result<String> {
        return try {
            val endpoint = when (config.provider) {
                AiProvider.DEEPSEEK -> "$DEEPSEEK_BASE/chat/completions"
                else -> "${normalizedCustomBase(config)}/chat/completions"
            }
            val systemPrompt = buildSystemPrompt(personality, memoryContext)
            val payload = JsonObject().apply {
                addProperty("model", config.model)
                add("messages", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "system")
                        addProperty("content", systemPrompt)
                    })
                    history.forEach { turn ->
                        if (turn.text.isBlank()) return@forEach
                        add(JsonObject().apply {
                            addProperty("role", if (turn.role == "user") "user" else "assistant")
                            addProperty("content", turn.text)
                        })
                    }
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        addProperty("content", prompt)
                    })
                })
                addProperty("stream", false)
            }
            val request = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer ${config.apiKey}")
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            val (code, body) = executeWithRateLimitRetry(request)
            if (code !in 200..299) {
                return Result.failure(
                    Exception(
                        friendlyHttpError(
                            code,
                            extractApiErrorMessage(body),
                            config.apiKey,
                            config.model
                        )
                    )
                )
            }
            val root = JsonParser().parse(body).asJsonObject
            val reply = root.getAsJsonArray("choices")
                ?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("message")
                ?.get("content")?.asString
            if (reply.isNullOrBlank()) {
                Result.failure(Exception("AI से कोई जवाब नहीं मिला। कृपया Model या API Key जाँचें।"))
            } else {
                Result.success(reply)
            }
        } catch (e: Exception) {
            Result.failure(Exception("नेटवर्क त्रुटि: API सर्वर से संपर्क नहीं हो सका। इंटरनेट कनेक्शन जाँचें।"))
        }
    }

    /**
     * Executes a request and retries at most [maxRetries] times on HTTP 429
     * with a short bounded backoff. Returns (statusCode, responseBody).
     */
    private fun executeWithRateLimitRetry(
        request: Request,
        maxRetries: Int = 1
    ): Pair<Int, String> {
        var attempt = 0
        while (true) {
            val result: Pair<Int, String>? = client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code == 429 && attempt < maxRetries) {
                    null
                } else {
                    response.code to body
                }
            }
            if (result != null) return result
            attempt++
            try {
                Thread.sleep(1500L * attempt)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return 429 to ""
            }
        }
    }

    private fun normalizeEndpoint(value: String, suffix: String): String {
        val base = value.trim().trimEnd('/').removeSuffix(suffix)
        return base.trimEnd('/')
    }

    private fun normalizedCustomBase(config: ApiConfig): String =
        normalizeEndpoint(config.customBaseUrl, "/chat/completions")

    private fun validateConfig(config: ApiConfig): String? {
        if (config.apiKey.isBlank()) {
            return "API Key खाली है। कृपया Settings में API Key डालें और Save करें।"
        }
        if (config.model.isBlank()) {
            return "API Model खाली है। कृपया Settings में Model चुनें या डालें।"
        }
        if (config.provider == AiProvider.CUSTOM) {
            val base = config.customBaseUrl.trim()
            if (base.isBlank()) return "Custom API Base URL खाली है।"
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                return "Base URL http:// या https:// से शुरू होना चाहिए।"
            }
        }
        return null
    }

    private fun validateConfigForConnection(config: ApiConfig): String? {
        if (config.apiKey.isBlank()) {
            return "API Key खाली है। कृपया पहले API Key डालें।"
        }
        if (config.model.isBlank()) {
            return "API Model खाली है। कृपया Settings में Model चुनें।"
        }
        if (config.provider == AiProvider.CUSTOM) {
            val base = config.customBaseUrl.trim()
            if (base.isBlank()) return "Custom API Base URL खाली है।"
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                return "Base URL http:// या https:// से शुरू होना चाहिए।"
            }
        }
        return null
    }

    private fun parseGeminiModels(body: String): List<String> {
        return try {
            val root = JsonParser().parse(body).asJsonObject
            val array = root.getAsJsonArray("models") ?: return emptyList()
            val result = mutableListOf<String>()
            for (element in array) {
                if (!element.isJsonObject) continue
                val obj = element.asJsonObject
                val supportsGenerate = try {
                    val methods = obj.getAsJsonArray("supportedGenerationMethods")
                    methods == null || methods.any { it.asString == "generateContent" }
                } catch (e: Exception) {
                    false
                }
                if (!supportsGenerate) continue
                val rawName = obj.get("name")?.asString ?: continue
                val modelId = rawName.removePrefix("models/")
                if (modelId.isNotBlank() && modelId !in result) result.add(modelId)
            }
            result
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun parseOpenAiModels(body: String): List<String> {
        return try {
            val root = JsonParser().parse(body).asJsonObject
            val array = root.getAsJsonArray("data") ?: return emptyList()
            val result = mutableListOf<String>()
            for (element in array) {
                if (!element.isJsonObject) continue
                val id = element.asJsonObject.get("id")?.asString ?: continue
                if (id.isNotBlank() && id !in result) result.add(id)
            }
            result
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun extractApiErrorMessage(body: String): String {
        return try {
            val root = JsonParser().parse(body).asJsonObject
            val errorElement = root.get("error")
            when {
                errorElement == null -> ""
                errorElement.isJsonObject -> {
                    val obj = errorElement.asJsonObject
                    obj.get("message")?.asString
                        ?: obj.get("status")?.asString
                        ?: ""
                }
                errorElement.isJsonPrimitive -> errorElement.asString
                else -> ""
            }
        } catch (e: Exception) {
            ""
        }
    }

    private fun friendlyHttpError(code: Int, message: String, apiKey: String, model: String): String {
        val safeMessage = sanitize(message, apiKey).take(180)
        val lowerMessage = safeMessage.lowercase()
        val modelIssue = lowerMessage.contains("not found") ||
            lowerMessage.contains("does not exist") ||
            lowerMessage.contains("not supported") ||
            lowerMessage.contains("not available") ||
            lowerMessage.contains("unsupported model") ||
            lowerMessage.contains("unknown model")
        if ((code == 404 || (code == 400 && modelIssue)) && model.isNotBlank()) {
            return "Model '$model' आपके API Key/Account पर उपलब्ध नहीं है या गलत है। " +
                "कृपया Settings में दूसरा Model चुनें।" +
                if (safeMessage.isBlank()) "" else " ($safeMessage)"
        }
        val prefix = when (code) {
            400 -> "Bad Request"
            401 -> "Unauthorized (API Key गलत है)"
            403 -> "Forbidden (API Key या अनुमति की समस्या)"
            404 -> "Not Found (Model या URL गलत है)"
            429 -> "Too Many Requests (Rate Limit — कृपया थोड़ी देर बाद प्रयास करें)"
            500, 502, 503 -> "Server Error"
            else -> "HTTP $code"
        }
        return if (safeMessage.isBlank()) "Error: $prefix" else "Error: $prefix — $safeMessage"
    }

    private fun sanitize(message: String, apiKey: String): String {
        var safe = message
        if (apiKey.isNotBlank()) {
            safe = safe.replace(apiKey, "***")
        }
        return safe
    }

    private companion object {
        const val GEMINI_BASE = "https://generativelanguage.googleapis.com"
        const val DEEPSEEK_BASE = "https://api.deepseek.com"
    }
}
