package com.pooja.ai.data.repository

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pooja.ai.data.attachment.AttachmentRules
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.ApiConfig
import com.pooja.ai.data.settings.Personality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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

/** An image/PDF attached to the current user message (base64 encoded bytes). */
data class AiAttachment(
    val name: String,
    val mimeType: String,
    val base64: String
)

/** Pure SSE / response parsing helpers shared by streaming and non-streaming calls. */
object AiStreamParser {

    fun extractSsePayload(line: String): String? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("data:")) return null
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isBlank() || payload == "[DONE]") return null
        return payload
    }

    fun parseGeminiText(json: String): String? {
        return try {
            val root = JsonParser().parse(json).asJsonObject
            val candidates = root.getAsJsonArray("candidates") ?: return null
            val builder = StringBuilder()
            for (candidate in candidates) {
                if (!candidate.isJsonObject) continue
                val contentObj = candidate.asJsonObject
                    .get("content")
                    ?.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?: continue
                val parts = contentObj.get("parts")
                    ?.takeIf { it.isJsonArray }
                    ?.asJsonArray
                    ?: continue
                for (partElement in parts) {
                    if (!partElement.isJsonObject) continue
                    val part = partElement.asJsonObject
                    val thought = try {
                        part.get("thought")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
                    } catch (e: Exception) {
                        false
                    }
                    if (thought) continue
                    val textElement = part.get("text") ?: continue
                    if (textElement.isJsonPrimitive) {
                        builder.append(textElement.asString)
                    }
                }
            }
            builder.toString().ifBlank { null }
        } catch (e: Exception) {
            null
        }
    }

    fun parseOpenAiText(json: String, delta: Boolean): String? {
        return try {
            val root = JsonParser().parse(json).asJsonObject
            val choices = root.getAsJsonArray("choices") ?: return null
            val builder = StringBuilder()
            for (choiceElement in choices) {
                if (!choiceElement.isJsonObject) continue
                val choice = choiceElement.asJsonObject
                val deltaObj = choice.get("delta")?.takeIf { it.isJsonObject }?.asJsonObject
                val messageObj = choice.get("message")?.takeIf { it.isJsonObject }?.asJsonObject
                val container = if (delta) {
                    deltaObj ?: messageObj ?: continue
                } else {
                    messageObj ?: continue
                }
                val content = container.get("content") ?: continue
                if (content.isJsonPrimitive) {
                    builder.append(content.asString)
                }
            }
            builder.toString().ifBlank { null }
        } catch (e: Exception) {
            null
        }
    }

    fun parseFullResponse(provider: AiProvider, raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        return when (provider) {
            AiProvider.GEMINI -> parseGeminiText(trimmed)
            else -> parseOpenAiText(trimmed, delta = false)
        }
    }
}

/** Pure payload helpers kept separate so unit tests can inspect the exact request JSON. */
object AiPayloadBuilder {
    fun buildGeminiContents(
        history: List<AiTurn>,
        attachments: List<AiAttachment>,
        prompt: String
    ): JsonArray = JsonArray().apply {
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
                attachments.forEach { attachment ->
                    add(JsonObject().apply {
                        add("inlineData", JsonObject().apply {
                            addProperty("mimeType", attachment.mimeType)
                            addProperty("data", attachment.base64)
                        })
                    })
                }
                add(JsonObject().apply { addProperty("text", prompt) })
            })
        })
    }

    fun validateAttachments(attachments: List<AiAttachment>): String? {
        if (attachments.size > AttachmentRules.MAX_ATTACHMENTS) {
            return "एक संदेश में अधिकतम ${AttachmentRules.MAX_ATTACHMENTS} attachments भेजे जा सकते हैं।"
        }
        for (attachment in attachments) {
            val mime = AttachmentRules.normalizeMime(attachment.mimeType)
                ?: return "Attachment का MIME प्रकार गायब है। दोबारा attach करें।"
            if (!AttachmentRules.isSupportedMime(mime)) {
                return "सिर्फ Image या PDF फ़ाइल भेजी जा सकती है।"
            }
            if (attachment.base64.isBlank()) {
                return "Attachment डेटा खाली है। दोबारा attach करें।"
            }
        }
        return null
    }
}

/**
 * Provider-agnostic AI client supporting Google Gemini, DeepSeek and any
 * OpenAI-compatible Custom API. API keys are never logged.
 *
 * - The exact selected model is always used; no silent model fallback.
 * - Streaming via SSE for Gemini and OpenAI-compatible endpoints.
 * - HTTP 429 (rate limit) is retried at most once with a short bounded delay.
 * - Image/PDF inline attachments are supported honestly only where the
 *   provider/model supports them (Gemini inlineData); other providers return
 *   a clear unsupported-input error instead of silently ignoring attachments.
 */
class AiRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    /**
     * Non-streaming request kept for callers that only need the final text.
     * Chat and voice both use [streamMessage] with an optional delta callback.
     */
    suspend fun sendMessage(
        config: ApiConfig,
        personality: Personality,
        prompt: String,
        history: List<AiTurn> = emptyList(),
        memoryContext: String = "",
        attachments: List<AiAttachment> = emptyList(),
        webContext: String = "",
        adaptationGuidance: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val validationError = validateConfig(config, attachments)
        if (validationError != null) {
            return@withContext Result.failure(Exception(validationError))
        }
        try {
            val request = buildRequest(
                config = config,
                personality = personality,
                prompt = prompt,
                history = history,
                memoryContext = memoryContext,
                attachments = attachments,
                webContext = webContext,
                stream = false,
                adaptationGuidance = adaptationGuidance
            )
            val (code, body) = executeWithRateLimitRetry(request)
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
            val reply = AiStreamParser.parseFullResponse(config.provider, body)
            if (reply.isNullOrBlank()) {
                Result.failure(Exception("AI से कोई जवाब नहीं मिला। कृपया Model या API Key जाँचें।"))
            } else {
                Result.success(reply)
            }
        } catch (e: Exception) {
            Result.failure(
                Exception("नेटवर्क त्रुटि: API सर्वर से संपर्क नहीं हो सका। इंटरनेट कनेक्शन जाँचें।")
            )
        }
    }

    /**
     * Streaming request. Calls [onDelta] as text chunks arrive and returns the
     * complete reply. Cancelling the calling coroutine cancels the HTTP call.
     */
    suspend fun streamMessage(
        config: ApiConfig,
        personality: Personality,
        prompt: String,
        history: List<AiTurn> = emptyList(),
        memoryContext: String = "",
        attachments: List<AiAttachment> = emptyList(),
        webContext: String = "",
        adaptationGuidance: String = "",
        onDelta: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        val validationError = validateConfig(config, attachments)
        if (validationError != null) {
            return@withContext Result.failure(Exception(validationError))
        }
        val request = buildRequest(
            config = config,
            personality = personality,
            prompt = prompt,
            history = history,
            memoryContext = memoryContext,
            attachments = attachments,
            webContext = webContext,
            stream = true,
            adaptationGuidance = adaptationGuidance
        )
        executeStreaming(request, config, onDelta)
    }

    private fun buildRequest(
        config: ApiConfig,
        personality: Personality,
        prompt: String,
        history: List<AiTurn>,
        memoryContext: String,
        attachments: List<AiAttachment>,
        webContext: String,
        stream: Boolean,
        adaptationGuidance: String
    ): Request {
        return when (config.provider) {
            AiProvider.GEMINI -> buildGeminiRequest(
                config, personality, prompt, history, memoryContext, attachments, webContext, stream,
                adaptationGuidance
            )
            AiProvider.DEEPSEEK, AiProvider.CUSTOM -> buildOpenAiRequest(
                config, personality, prompt, history, memoryContext, webContext, stream,
                adaptationGuidance
            )
            AiProvider.AUTO -> throw IllegalArgumentException("Auto mode must be resolved before calling a provider")
            AiProvider.LOCAL -> throw IllegalArgumentException("DREAM Personal AI is routed by SmartAiRouter, not cloud HTTP")
        }
    }

    private fun buildSystemPrompt(
        personality: Personality,
        memoryContext: String,
        webContext: String,
        adaptationGuidance: String = ""
    ): String {
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale("hi", "IN")).format(Date())
        val builder = StringBuilder()
        builder.append(personality.systemPrompt)
        builder.append("\n\n[जरूरी निर्देश]\n")
        builder.append("- आप एक AI साथी हैं; कभी यह दावा मत करें कि आप असली इंसान हैं।\n")
        builder.append("- पिछली बातचीत और सेव की गई यादों का उपयोग करें, एक ही बात बार-बार मत पूछें।\n")
        builder.append("- यूज़र जिस भाषा (हिंदी/अंग्रेजी/हिंग्लिश) में पूछे, उसी भाषा में स्वाभाविक जवाब दें।\n")
        builder.append("- सामान्य छोटे सवालों के जवाब संक्षिप्त रखें, लेकिन अगर यूज़र विस्तृत जानकारी, निबंध, समझाने, कोड या दस्तावेज़ विश्लेषण माँगे तो पूरा और संरचित जवाब दें।\n")
        builder.append("- Markdown का उपयोग कर सकते हैं: **bold**, सूचियाँ, और कोड के लिए भाषा-नाम सहित fenced code blocks (```).\n")
        builder.append("- वर्तमान दिनांक व समय: $now\n")
        if (adaptationGuidance.isNotBlank()) {
            builder.append("\n[वर्तमान टोन व प्रतिक्रिया शैली]\n")
            builder.append(adaptationGuidance.take(1400))
            builder.append("\n")
            builder.append("- गंभीर, पेशेवर या भावनात्मक रूप से संवेदनशील बातचीत में रोमांस/फ्लर्ट/छेड़ बिल्कुल न करें; स्पष्ट, संतुलित और मददगार रहें।\n")
            builder.append("- कभी स्पष्ट/अश्लील या sexual सामग्री न दें; यूज़र की सीमा और असहमति का सम्मान करें।\n")
        }
        if (memoryContext.isNotBlank()) {
            builder.append("\n[उपयोगकर्ता की सेव की गई यादें और पसंद]\n")
            builder.append(memoryContext.take(4000))
            builder.append("\n")
        }
        if (webContext.isNotBlank()) {
            builder.append("\n[वेब खोज से प्राप्त ताज़ा जानकारी]\n")
            builder.append(webContext.take(6000))
            builder.append("\n")
            builder.append("- उपरोक्त वेब परिणाम वर्तमान/ताज़ा जानकारी के लिए हैं; जहाँ उपयुक्त हो स्रोत का नाम/URL बताएँ।\n")
            builder.append("- अगर वेब परिणाम प्रश्न का उत्तर देने के लिए पर्याप्त नहीं हैं तो साफ़ बताएँ, नकली जानकारी न गढ़ें।\n")
        }
        return builder.toString()
    }

    private fun buildGeminiRequest(
        config: ApiConfig,
        personality: Personality,
        prompt: String,
        history: List<AiTurn>,
        memoryContext: String,
        attachments: List<AiAttachment>,
        webContext: String,
        stream: Boolean,
        adaptationGuidance: String = ""
    ): Request {
        val method = if (stream) "streamGenerateContent?alt=sse&" else "generateContent?"
        val url = "$GEMINI_BASE/v1beta/models/${config.model}:$method" +
            "key=${URLEncoder.encode(config.apiKey, "UTF-8")}"
        val systemPrompt = buildSystemPrompt(personality, memoryContext, webContext, adaptationGuidance)
        val payload = JsonObject().apply {
            add("systemInstruction", JsonObject().apply {
                add("parts", JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", systemPrompt) })
                })
            })
            add("contents", AiPayloadBuilder.buildGeminiContents(history, attachments, prompt))
            add("generationConfig", JsonObject().apply { addProperty("temperature", 0.85) })
        }
        val builder = Request.Builder()
            .url(url)
            .header("Accept", if (stream) "text/event-stream" else "application/json")
            .post(payload.toString().toRequestBody(jsonType))
        return builder.build()
    }

    private fun buildOpenAiRequest(
        config: ApiConfig,
        personality: Personality,
        prompt: String,
        history: List<AiTurn>,
        memoryContext: String,
        webContext: String,
        stream: Boolean,
        adaptationGuidance: String = ""
    ): Request {
        val endpoint = when (config.provider) {
            AiProvider.CUSTOM -> normalizedCustomBase(config) + "/chat/completions"
            else -> throw IllegalArgumentException("${config.provider.label} cloud API endpoint नहीं है")
        }
        val systemPrompt = buildSystemPrompt(personality, memoryContext, webContext, adaptationGuidance)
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
            addProperty("stream", stream)
        }
        return Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Accept", if (stream) "text/event-stream" else "application/json")
            .post(payload.toString().toRequestBody(jsonType))
            .build()
    }

    private suspend fun executeStreaming(
        request: Request,
        config: ApiConfig,
        onDelta: (String) -> Unit
    ): Result<String> {
        val maxRetries = 1
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val call = client.newCall(request)
            val job = currentCoroutineContext()[Job]
            val handle = job?.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }
            var retryNeeded = false
            try {
                call.execute().use { response ->
                    val code = response.code
                    if (code == 429 && attempt < maxRetries) {
                        retryNeeded = true
                    } else if (code !in 200..299) {
                        val body = response.body?.string().orEmpty()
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
                    } else {
                        val source = response.body?.source()
                            ?: return Result.failure(Exception("AI से खाली जवाब मिला।"))
                        val full = StringBuilder()
                        val raw = StringBuilder()
                        var sawSseData = false
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val line = source.readUtf8Line() ?: break
                            raw.append(line).append('\n')
                            val payload = AiStreamParser.extractSsePayload(line)
                            if (payload != null) {
                                sawSseData = true
                                val delta = when (config.provider) {
                                    AiProvider.GEMINI -> AiStreamParser.parseGeminiText(payload)
                                    else -> AiStreamParser.parseOpenAiText(payload, delta = true)
                                }
                                if (!delta.isNullOrEmpty()) {
                                    full.append(delta)
                                    onDelta(delta)
                                }
                            }
                        }
                        if (!sawSseData || full.isEmpty()) {
                            // Some gateways ignore stream=true and return a normal JSON body.
                            val fallbackText = AiStreamParser.parseFullResponse(config.provider, raw.toString())
                            if (!fallbackText.isNullOrBlank() && full.isEmpty()) {
                                full.append(fallbackText)
                                onDelta(fallbackText)
                            }
                        }
                        val reply = full.toString()
                        if (reply.isBlank()) {
                            return Result.failure(
                                Exception("AI से कोई जवाब नहीं मिला। कृपया Model या API Key जाँचें।")
                            )
                        }
                        return Result.success(reply)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                return Result.failure(
                    Exception("नेटवर्क त्रुटि: API सर्वर से संपर्क नहीं हो सका। इंटरनेट कनेक्शन जाँचें।")
                )
            } finally {
                handle?.dispose()
            }
            if (retryNeeded) {
                attempt++
                delay(1500L * attempt)
                continue
            }
            return Result.failure(Exception("अज्ञात त्रुटि: AI अनुरोध पूरा नहीं हो सका।"))
        }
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
                AiProvider.AUTO, AiProvider.LOCAL -> emptyList()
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
                            "कृपया Settings में उपलब्ध Model चुनें या Models API से लाएँ।"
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

    /** Dynamically fetch models for Gemini, DeepSeek or a Custom OpenAI-compatible API. */
    suspend fun fetchModels(
        provider: AiProvider,
        apiKey: String,
        customBaseUrl: String = ""
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        if (provider == AiProvider.AUTO) {
            return@withContext Result.failure(Exception("Auto Mode की Models नहीं होतीं; Gemini या DeepSeek चुनें।"))
        }
        if (provider == AiProvider.LOCAL) {
            return@withContext Result.failure(Exception("DREAM Personal AI offline model है — GGUF फ़ाइल import/download करें, API models सूची नहीं है।"))
        }
        if (apiKey.isBlank()) {
            return@withContext Result.failure(Exception("Models लाने के लिए पहले ${provider.label} API Key डालें।"))
        }
        try {
            val config = ApiConfig(
                provider = provider,
                apiKey = apiKey.trim(),
                model = "",
                customBaseUrl = customBaseUrl
            )
            val request = Request.Builder().url(modelsUrl(config)).get().apply {
                if (provider != AiProvider.GEMINI) {
                    header("Authorization", "Bearer ${config.apiKey}")
                }
            }.build()
            val (code, body) = executeWithRateLimitRetry(request)
            if (code !in 200..299) {
                return@withContext Result.failure(
                    Exception(friendlyHttpError(code, extractApiErrorMessage(body), apiKey, ""))
                )
            }
            val models = when (provider) {
                AiProvider.GEMINI -> parseGeminiModels(body)
                else -> parseOpenAiModels(body)
            }
            if (models.isEmpty()) {
                Result.failure(Exception("${provider.label} API से कोई उपलब्ध Model नहीं मिला।"))
            } else {
                Result.success(models)
            }
        } catch (e: Exception) {
            Result.failure(Exception("नेटवर्क त्रुटि: ${provider.label} Models लोड नहीं हो सके। इंटरनेट कनेक्शन जाँचें।"))
        }
    }

    /** Backwards-compatible helper used by the settings screen. */
    suspend fun fetchGeminiModels(apiKey: String): Result<List<String>> =
        fetchModels(AiProvider.GEMINI, apiKey)

    private fun modelsUrl(config: ApiConfig): String = when (config.provider) {
        AiProvider.GEMINI ->
            "$GEMINI_BASE/v1beta/models?pageSize=1000&key=${URLEncoder.encode(config.apiKey, "UTF-8")}"
        AiProvider.DEEPSEEK -> "$DEEPSEEK_BASE/models"
        AiProvider.CUSTOM -> "${normalizedCustomBase(config)}/models"
        AiProvider.AUTO -> throw IllegalArgumentException("Auto mode has no models endpoint")
        AiProvider.LOCAL -> throw IllegalArgumentException("Local model has no models endpoint")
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

    private fun validateConfig(config: ApiConfig, attachments: List<AiAttachment>): String? {
        if (config.provider == AiProvider.AUTO) {
            return "Auto Mode सीधे API नहीं बुलाता; Gemini/DeepSeek चुनें।"
        }
        if (config.provider == AiProvider.LOCAL) {
            return "DREAM Personal AI offline provider है; यह cloud API नहीं बुलाता।"
        }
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
        if (attachments.isNotEmpty()) {
            if (config.provider != AiProvider.GEMINI) {
                return "चुना गया Provider (${config.provider.label}) Image/PDF input support नहीं करता। " +
                    "कृपया Gemini चुनें या attachment हटाएँ।"
            }
            AiPayloadBuilder.validateAttachments(attachments)?.let { return it }
        }
        return null
    }

    private fun validateConfigForConnection(config: ApiConfig): String? {
        if (config.provider == AiProvider.AUTO) {
            return "Auto Mode के लिए अलग Connection Test नहीं है; Gemini या DeepSeek की Key जाँचें।"
        }
        if (config.provider == AiProvider.LOCAL) {
            return "DREAM Personal AI offline model status Settings में देखें (API Key ज़रूरी नहीं)।"
        }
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
                "कृपया Settings में दूसरा Model चुनें या Models API से लाएँ।" +
                if (safeMessage.isBlank()) "" else " ($safeMessage)"
        }
        val prefix = when (code) {
            400 -> "Bad Request"
            401 -> "Unauthorized (API Key गलत है)"
            402 -> "Payment Required (API Credit/Plan समाप्त)"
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
