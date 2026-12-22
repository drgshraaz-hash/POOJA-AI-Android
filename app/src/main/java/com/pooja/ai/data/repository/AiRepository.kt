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
import java.util.concurrent.TimeUnit

/**
 * Provider-agnostic AI client supporting Gemini, DeepSeek and any
 * OpenAI-compatible Custom API. API keys are never logged.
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
        prompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val validationError = validateConfig(config)
        if (validationError != null) {
            return@withContext Result.failure(Exception(validationError))
        }
        when (config.provider) {
            AiProvider.GEMINI -> callGemini(config, personality, prompt)
            AiProvider.DEEPSEEK, AiProvider.CUSTOM -> callOpenAiCompatible(config, personality, prompt)
        }
    }

    suspend fun testConnection(config: ApiConfig): Result<String> = withContext(Dispatchers.IO) {
        val validationError = validateConfigForConnection(config)
        if (validationError != null) {
            return@withContext Result.failure(Exception(validationError))
        }
        try {
            val url = when (config.provider) {
                AiProvider.GEMINI ->
                    "$GEMINI_BASE/v1beta/models?key=${URLEncoder.encode(config.apiKey, "UTF-8")}"
                AiProvider.DEEPSEEK -> "$DEEPSEEK_BASE/models"
                AiProvider.CUSTOM -> "${normalizedCustomBase(config)}/models"
            }
            val builder = Request.Builder().url(url).get()
            if (config.provider != AiProvider.GEMINI) {
                builder.header("Authorization", "Bearer ${config.apiKey}")
            }
            client.newCall(builder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val count = countModels(body)
                    val message = if (count > 0) "Connected • $count models उपलब्ध" else "Connected"
                    Result.success(message)
                } else {
                    Result.failure(
                        Exception(
                            friendlyHttpError(
                                response.code,
                                extractApiErrorMessage(body),
                                config.apiKey
                            )
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception("नेटवर्क त्रुटि: API सर्वर से संपर्क नहीं हो सका। इंटरनेट कनेक्शन जाँचें।"))
        }
    }

    private fun callGemini(
        config: ApiConfig,
        personality: Personality,
        prompt: String
    ): Result<String> {
        return try {
            val url = "$GEMINI_BASE/v1beta/models/${config.model}:generateContent" +
                "?key=${URLEncoder.encode(config.apiKey, "UTF-8")}"
            val payload = JsonObject().apply {
                add("systemInstruction", JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", personality.systemPrompt) })
                    })
                })
                add("contents", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        add("parts", JsonArray().apply {
                            add(JsonObject().apply { addProperty("text", prompt) })
                        })
                    })
                })
                add("generationConfig", JsonObject().apply { addProperty("temperature", 0.8) })
            }
            val request = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return Result.failure(
                        Exception(
                            friendlyHttpError(
                                response.code,
                                extractApiErrorMessage(body),
                                config.apiKey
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
            }
        } catch (e: Exception) {
            Result.failure(Exception("नेटवर्क त्रुटि: API सर्वर से संपर्क नहीं हो सका। इंटरनेट कनेक्शन जाँचें।"))
        }
    }

    private fun callOpenAiCompatible(
        config: ApiConfig,
        personality: Personality,
        prompt: String
    ): Result<String> {
        return try {
            val endpoint = when (config.provider) {
                AiProvider.DEEPSEEK -> "$DEEPSEEK_BASE/chat/completions"
                else -> "${normalizedCustomBase(config)}/chat/completions"
            }
            val payload = JsonObject().apply {
                addProperty("model", config.model)
                add("messages", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "system")
                        addProperty("content", personality.systemPrompt)
                    })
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
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return Result.failure(
                        Exception(
                            friendlyHttpError(
                                response.code,
                                extractApiErrorMessage(body),
                                config.apiKey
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
            }
        } catch (e: Exception) {
            Result.failure(Exception("नेटवर्क त्रुटि: API सर्वर से संपर्क नहीं हो सका। इंटरनेट कनेक्शन जाँचें।"))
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
        if (config.provider == AiProvider.CUSTOM) {
            val base = config.customBaseUrl.trim()
            if (base.isBlank()) return "Custom API Base URL खाली है।"
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                return "Base URL http:// या https:// से शुरू होना चाहिए।"
            }
        }
        return null
    }

    private fun countModels(body: String): Int {
        return try {
            val root = JsonParser().parse(body).asJsonObject
            root.getAsJsonArray("data")?.size()
                ?: root.getAsJsonArray("models")?.size()
                ?: 0
        } catch (e: Exception) {
            0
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

    private fun friendlyHttpError(code: Int, message: String, apiKey: String): String {
        val safeMessage = sanitize(message, apiKey).take(180)
        val prefix = when (code) {
            400 -> "Bad Request"
            401 -> "Unauthorized (API Key गलत है)"
            403 -> "Forbidden (API Key या अनुमति की समस्या)"
            404 -> "Not Found (Model या URL गलत है)"
            429 -> "Too Many Requests (Limit पूरी हुई)"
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
