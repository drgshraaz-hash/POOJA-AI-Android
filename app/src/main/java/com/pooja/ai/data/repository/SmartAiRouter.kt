package com.pooja.ai.data.repository

import com.pooja.ai.assistant.ConversationToneAnalyzer
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.ApiConfig
import com.pooja.ai.data.settings.SettingsRepository

data class AiReply(
    val text: String,
    val provider: AiProvider,
    val model: String,
    val switchedFrom: AiProvider? = null,
    val searchedWeb: Boolean = false,
    val webSearchError: String? = null
)

/**
 * Routes requests to the selected AI provider:
 *
 * - Explicit Gemini / DeepSeek / Custom: only that provider is used. If it is
 *   not configured or fails, a clear error is returned (no silent switching).
 * - Auto Mode: tries configured providers in order (Gemini, then DeepSeek, then
 *   Custom). A fallback is only attempted if no response text was streamed yet.
 *
 * Web search (when enabled and the question needs fresh information) runs once
 * and its results are passed as context to the chosen provider.
 */
class SmartAiRouter(
    private val settingsRepository: SettingsRepository,
    private val aiRepository: AiRepository = AiRepository(),
    private val webSearchService: WebSearchService = WebSearchService()
) {

    suspend fun sendMessage(
        prompt: String,
        history: List<AiTurn> = emptyList(),
        memoryContext: String = "",
        attachments: List<AiAttachment> = emptyList(),
        providerOverride: AiProvider? = null,
        allowWebSearch: Boolean = true,
        onStage: (String) -> Unit = {},
        onDelta: (String) -> Unit = {}
    ): Result<AiReply> {
        val configuredActive = settingsRepository.getProvider()
        val requestedMode = providerOverride ?: configuredActive
        val autoMode = requestedMode == AiProvider.AUTO
        val explicitProvider = if (autoMode) null else requestedMode
        val personality = settingsRepository.getPersonality()
        // Adapt the system prompt to the current message's tone/context. Serious,
        // professional and empathetic turns suppress romance/flirting even when
        // the manual persona is Romantic/Playful.
        val resolvedPersona = ConversationToneAnalyzer.resolve(
            settingsRepository.getPersonaMode(),
            prompt
        )
        val adaptationGuidance = resolvedPersona.promptGuidance

        var candidates: List<AiProvider> = if (explicitProvider != null) {
            listOf(explicitProvider)
        } else {
            AiProvider.apiProviders
        }
        if (attachments.isNotEmpty() && explicitProvider == null) {
            // Only Gemini supports inline image/PDF input in this app.
            candidates = listOf(AiProvider.GEMINI)
        }

        fun keyFor(provider: AiProvider): String = settingsRepository.getApiKey(provider).trim()
        fun modelFor(provider: AiProvider): String = settingsRepository.getModel(provider).trim()
        fun isConfigured(provider: AiProvider): Boolean = keyFor(provider).isNotBlank() && modelFor(provider).isNotBlank()

        if (explicitProvider != null && !isConfigured(explicitProvider)) {
            return Result.failure(
                Exception(
                    "${explicitProvider.label} की API Key या Model सेट नहीं है। " +
                        "Settings में जाकर API Key Save करें और Model चुनें।"
                )
            )
        }
        if (autoMode && attachments.isNotEmpty() && !isConfigured(AiProvider.GEMINI)) {
            return Result.failure(
                Exception(
                    "Image/PDF समझने के लिए Gemini ज़रूरी है, लेकिन उसकी API Key सेट नहीं है। " +
                        "Settings में Gemini API Key सेव करें।"
                )
            )
        }

        val usable = candidates.filter { isConfigured(it) }
        if (usable.isEmpty()) {
            return Result.failure(
                Exception("Auto Mode: कोई भी AI Provider configured नहीं है। Settings में Gemini या DeepSeek की API Key सेव करें।")
            )
        }

        var webContext = ""
        var searchedWeb = false
        var webSearchError: String? = null
        if (allowWebSearch && settingsRepository.isWebSearchEnabled() && WebSearchParser.shouldSearch(prompt)) {
            onStage("वेब खोज रही हूँ...")
            val searchResult = webSearchService.search(prompt)
            if (searchResult.sources.isNotEmpty()) {
                webContext = searchResult.context
                searchedWeb = true
            }
            webSearchError = searchResult.error
        }

        val errors = mutableListOf<String>()
        var lastError: Throwable? = null

        for (provider in usable) {
            val key = keyFor(provider)
            val model = modelFor(provider)
            val config = ApiConfig(
                provider = provider,
                apiKey = key,
                model = model,
                customBaseUrl = settingsRepository.getCustomBaseUrl()
            )
            if (attachments.isNotEmpty()) {
                onStage("${provider.label} को image/PDF भेजी जा रही है...")
            } else {
                onStage("${provider.label} से जवाब ला रही हूँ...")
            }
            var emittedDelta = false
            val result = aiRepository.streamMessage(
                config = config,
                personality = personality,
                prompt = prompt,
                history = history,
                memoryContext = memoryContext,
                attachments = attachments,
                webContext = webContext,
                adaptationGuidance = adaptationGuidance,
                onDelta = { delta ->
                    emittedDelta = true
                    onDelta(delta)
                }
            )
            if (result.isSuccess) {
                val reply = result.getOrThrow()
                return Result.success(
                    AiReply(
                        text = reply,
                        provider = provider,
                        model = model,
                        switchedFrom = if (autoMode && provider != usable.first()) usable.first() else null,
                        searchedWeb = searchedWeb,
                        webSearchError = webSearchError
                    )
                )
            }
            val error = result.exceptionOrNull()
            lastError = error
            if (explicitProvider != null) {
                return Result.failure(error ?: Exception("AI request विफल रही।"))
            }
            if (emittedDelta) {
                // Partial response already reached the UI; retrying would duplicate text.
                return Result.failure(error ?: Exception("जवाब बीच में रुक गया।"))
            }
            errors.add("${provider.label}: ${error?.localizedMessage ?: "अज्ञात त्रुटि"}")
        }

        val message = when {
            errors.size > 1 -> "Auto Mode के सभी Providers विफल रहे:\n" + errors.joinToString("\n") { "• $it" }
            errors.isNotEmpty() -> errors.first()
            else -> lastError?.localizedMessage ?: "AI request विफल रही।"
        }
        return Result.failure(Exception(message))
    }
}
