package com.pooja.ai.data.repository

import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.ApiConfig
import com.pooja.ai.data.settings.SettingsRepository

data class AiReply(
    val text: String,
    val provider: AiProvider,
    val model: String,
    val switchedFrom: AiProvider? = null
)

/**
 * Routes requests to the user's active provider/model. Only if the active provider
 * is not configured or the request fails does it try another already-configured
 * provider (never a different model silently). The fallback is surfaced in [AiReply].
 */
class SmartAiRouter(
    private val settingsRepository: SettingsRepository,
    private val aiRepository: AiRepository = AiRepository()
) {

    suspend fun sendMessage(
        prompt: String,
        history: List<AiTurn> = emptyList(),
        memoryContext: String = ""
    ): Result<AiReply> {
        val active = settingsRepository.getProvider()
        val personality = settingsRepository.getPersonality()
        val ordered = listOf(active) + AiProvider.values().filter { it != active }
        var lastError: Throwable? = null
        var activeError: Throwable? = null

        for (provider in ordered) {
            val key = settingsRepository.getApiKey(provider).trim()
            val model = settingsRepository.getModel(provider).trim()
            if (key.isBlank() || model.isBlank()) {
                if (provider == active) {
                    activeError = Exception(
                        "${provider.label} की API Key या Model सेट नहीं है। Settings में जाकर Save API Key करें।"
                    )
                }
                continue
            }
            val config = ApiConfig(
                provider = provider,
                apiKey = key,
                model = model,
                customBaseUrl = settingsRepository.getCustomBaseUrl()
            )
            val result = aiRepository.sendMessage(
                config = config,
                personality = personality,
                prompt = prompt,
                history = history,
                memoryContext = memoryContext
            )
            if (result.isSuccess) {
                val reply = result.getOrThrow()
                return Result.success(
                    AiReply(
                        text = reply,
                        provider = provider,
                        model = model,
                        switchedFrom = if (provider != active) active else null
                    )
                )
            } else {
                val error = result.exceptionOrNull()
                if (provider == active) {
                    activeError = error
                }
                if (lastError == null) lastError = error
            }
        }
        val errorMessage = when {
            activeError != null -> activeError?.localizedMessage ?: "AI request विफल रही।"
            lastError != null -> lastError?.localizedMessage ?: "AI request विफल रही।"
            else -> "कोई AI Provider configured नहीं है। Settings में API Key सेव करें।"
        }
        return Result.failure(Exception(errorMessage))
    }
}
