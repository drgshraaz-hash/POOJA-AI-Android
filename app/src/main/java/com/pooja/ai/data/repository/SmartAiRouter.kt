package com.pooja.ai.data.repository

import com.pooja.ai.assistant.ConversationToneAnalyzer
import com.pooja.ai.data.localai.LocalAiManager
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.ApiConfig
import com.pooja.ai.data.settings.Personality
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
 * - DREAM Personal AI (LOCAL): runs only the on-device llama.cpp boundary. If
 *   the native engine/model is unavailable, returns an explicit error — never
 *   a fabricated answer and never silently falls back to cloud.
 * - Local AI Only privacy lock: when enabled, cloud providers and web search
 *   are never contacted; only DREAM Personal AI is allowed.
 * - Explicit Gemini / DeepSeek / Custom: only that provider is used. If it is
 *   not configured or fails, a clear error is returned (no silent switching).
 * - Auto Mode: optionally tries the installed DREAM Personal AI first when
 *   "prefer local" is ON, then configured cloud providers in order
 *   (Gemini → DeepSeek → Custom). A fallback is only attempted if no response
 *   text was streamed yet.
 */
class SmartAiRouter(
    private val settingsRepository: SettingsRepository,
    private val aiRepository: AiRepository = AiRepository(),
    private val webSearchService: WebSearchService = WebSearchService(),
    private val localAiManager: LocalAiManager? = null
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
        val localOnly = settingsRepository.isLocalAiOnly()
        val autoMode = requestedMode == AiProvider.AUTO && !localOnly
        val explicitProvider = when {
            localOnly || requestedMode == AiProvider.LOCAL || autoMode -> null
            else -> requestedMode
        }
        val personality = settingsRepository.getPersonality()
        val resolvedPersona = ConversationToneAnalyzer.resolve(
            settingsRepository.getPersonaMode(),
            prompt
        )
        val adaptationGuidance = resolvedPersona.promptGuidance

        if (localOnly && attachments.isNotEmpty()) {
            return Result.failure(
                Exception(
                    "Local AI Only चालू है — DREAM Personal AI image/PDF attachments support नहीं करता। " +
                        "Attachment हटाएँ या Settings में Local AI Only बंद करें।"
                )
            )
        }

        if (localOnly || requestedMode == AiProvider.LOCAL) {
            val localResult = runLocal(
                prompt = prompt,
                history = history,
                memoryContext = memoryContext,
                personality = personality,
                adaptationGuidance = adaptationGuidance,
                onStage = onStage,
                onDelta = onDelta
            )
            if (localResult.isFailure && localOnly && requestedMode != AiProvider.LOCAL) {
                val reason = localResult.exceptionOrNull()?.localizedMessage ?: "DREAM Personal AI तैयार नहीं है।"
                return Result.failure(
                    Exception(
                        "Local AI Only चालू है, इसलिए ${requestedMode.label} cloud provider इस्तेमाल नहीं होगा।\n$reason"
                    )
                )
            }
            return localResult
        }

        var candidates: List<AiProvider> = if (explicitProvider != null) {
            listOf(explicitProvider)
        } else {
            AiProvider.apiProviders
        }
        if (attachments.isNotEmpty() && explicitProvider == null) {
            candidates = listOf(AiProvider.GEMINI)
        }

        fun keyFor(provider: AiProvider): String = settingsRepository.getApiKey(provider).trim()
        fun modelFor(provider: AiProvider): String = settingsRepository.getModel(provider).trim()
        fun isConfigured(provider: AiProvider): Boolean =
            keyFor(provider).isNotBlank() && modelFor(provider).isNotBlank()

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
        val errors = mutableListOf<String>()
        var lastError: Throwable? = null

        // Auto Mode prefers the installed on-device model when requested. A
        // partial local stream is never retried on cloud (would duplicate text).
        if (autoMode && settingsRepository.isPreferLocalAi() && attachments.isEmpty()) {
            val status = localAiManager?.status()
            if (status?.ready == true) {
                var localEmitted = false
                val localResult = runLocal(
                    prompt = prompt,
                    history = history,
                    memoryContext = memoryContext,
                    personality = personality,
                    adaptationGuidance = adaptationGuidance,
                    onStage = onStage,
                    onDelta = { delta ->
                        localEmitted = true
                        onDelta(delta)
                    }
                )
                localResult.fold(
                    onSuccess = { return Result.success(it) },
                    onFailure = { error ->
                        if (localEmitted) {
                            return Result.failure(error ?: Exception("Local AI जवाब बीच में रुक गया।"))
                        }
                        errors.add("DREAM Personal AI: ${error?.localizedMessage ?: "local inference विफल"}")
                    }
                )
            }
        }

        if (usable.isEmpty()) {
            val cloudMessage = "Auto Mode: कोई भी cloud AI Provider configured नहीं है। Settings में Gemini या DeepSeek की API Key सेव करें।"
            val localHint = if (autoMode && settingsRepository.isPreferLocalAi()) {
                val status = localAiManager?.status()
                " DREAM Personal AI: ${status?.blockingReason ?: "local manager उपलब्ध नहीं है।"}"
            } else {
                ""
            }
            val combined = buildString {
                append(if (errors.isEmpty()) cloudMessage else errors.joinToString("\n") { "• $it" })
                if (errors.isEmpty()) append(localHint)
            }
            return Result.failure(Exception(combined.trim()))
        }

        val cloudAllowed = !localOnly
        var webContext = ""
        var searchedWeb = false
        var webSearchError: String? = null
        if (cloudAllowed && allowWebSearch && settingsRepository.isWebSearchEnabled() &&
            WebSearchParser.shouldSearch(prompt)
        ) {
            onStage("वेब खोज रही हूँ...")
            val searchResult = webSearchService.search(prompt)
            if (searchResult.sources.isNotEmpty()) {
                webContext = searchResult.context
                searchedWeb = true
            }
            webSearchError = searchResult.error
        }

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

    private suspend fun runLocal(
        prompt: String,
        history: List<AiTurn>,
        memoryContext: String,
        personality: Personality,
        adaptationGuidance: String,
        onStage: (String) -> Unit,
        onDelta: (String) -> Unit
    ): Result<AiReply> {
        val manager = localAiManager
            ?: return Result.failure(Exception("DREAM Personal AI manager उपलब्ध नहीं है।"))
        val status = manager.status()
        if (!status.ready) {
            return Result.failure(
                Exception(
                    "DREAM Personal AI तैयार नहीं है:\n" +
                        (status.blockingReason ?: status.statusText)
                )
            )
        }
        onStage("DREAM Personal AI (on-device) जवाब तैयार कर रही है...")
        val systemPrompt = buildString {
            append(personality.systemPrompt)
            if (adaptationGuidance.isNotBlank()) {
                append("\n\n")
                append(adaptationGuidance)
            }
        }
        val result = manager.generate(
            prompt = prompt,
            history = history,
            memoryContext = memoryContext,
            systemPrompt = systemPrompt,
            onDelta = onDelta
        )
        return result.map { text ->
            AiReply(
                text = text,
                provider = AiProvider.LOCAL,
                model = settingsRepository.getModel(AiProvider.LOCAL).ifBlank { AiProvider.LOCAL.defaultModel }
            )
        }
    }
}
