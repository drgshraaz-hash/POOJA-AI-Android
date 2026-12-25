package com.pooja.ai.assistant

import com.pooja.ai.data.settings.AiProvider

/**
 * Result of understanding what kind of request the user sent.
 * [original] is the exact user text, [cleanedPrompt] is the question without any
 * wake word / "DeepSeek से पूछो" wrapper, and [provider] is set when the user
 * explicitly asked a provider (or Auto) to answer.
 */
data class ProviderDirectiveResult(
    val original: String,
    val cleanedPrompt: String,
    val provider: AiProvider?
)

/**
 * Pure, testable request routing helpers shared by the chat UI and voice service.
 * It only recognises explicit provider requests such as "DeepSeek से पूछो ..." or
 * "ask Gemini ..."; ordinary questions like "DeepSeek क्या है?" stay normal chat.
 */
object RequestRouter {

    private val WAKE_PREFIX = Regex(
        "^\\s*(?:(?:hey|ok|okay|hello|hi)\\s+|(?:सुनो|अरे|हे)\\s+)?(?:pooja|puja|पूजा|dream|ड्रीम)(?:\\s+ai)?\\s*[,!:।\\-–—]*\\s*",
        RegexOption.IGNORE_CASE
    )

    private val PROVIDER_ALIASES: List<Pair<AiProvider, List<String>>> = listOf(
        AiProvider.DEEPSEEK to listOf("deepseek", "deep seek", "दीपसीक", "डीपसीक", "डीप सीक"),
        AiProvider.GEMINI to listOf("gemini", "जेमिनी", "जैमिनी", "जेमनी"),
        AiProvider.AUTO to listOf("auto", "ऑटो"),
        AiProvider.LOCAL to listOf(
            "dream personal ai", "personal ai", "dream ai", "local ai", "localai", "local",
            "ड्रीम पर्सनल एआई", "पर्सनल एआई", "ड्रीम एआई", "लोकल एआई"
        )
    )

    private val VERBS = "(?:पूछो|पूछिए|पूछ|पूछना|pucho|poocho|ask|बताओ|बताइए|बता\\s+दो|बताओ\\s+ना)"

    fun stripWake(raw: String): String {
        var text = raw.trim()
        repeat(2) {
            val updated = text.replaceFirst(WAKE_PREFIX, "").trim()
            if (updated == text) return@repeat
            text = updated
        }
        return text.trim()
    }

    fun extractProviderDirective(raw: String): ProviderDirectiveResult {
        val withoutWake = stripWake(raw)
        if (withoutWake.isBlank()) {
            return ProviderDirectiveResult(raw, raw.trim(), null)
        }

        for ((provider, aliases) in PROVIDER_ALIASES) {
            val aliasGroup = aliases.joinToString("|")
            val patterns = listOf(
                // "DeepSeek से पूछो कि ..." / "deepseek se pucho ..."
                Regex(
                    "^\\s*(?:please\\s+)?(?:$aliasGroup)\\s*(?:से|se)\\s*$VERBS\\s*(?:कि|ki|that)?[\\s,:;।\\-]*(.+)$",
                    RegexOption.IGNORE_CASE
                ),
                // "ask deepseek to ..." / "पूछो gemini से कि ..."
                Regex(
                    "^\\s*(?:$VERBS)\\s+(?:$aliasGroup)\\s*(?:से|se|to|को|ko)?\\s*(?:कि|ki|that)?[\\s,:;।\\-]*(.+)$",
                    RegexOption.IGNORE_CASE
                ),
                // "DeepSeek: ..." / "gemini - ..."
                Regex(
                    "^\\s*(?:$aliasGroup)\\s*[:\\-–—]\\s*(.+)$",
                    RegexOption.IGNORE_CASE
                ),
                // "ask deepseek to explain ..." covered by pattern 2; also "deepseek को बोलो ..."
                Regex(
                    "^\\s*(?:$aliasGroup)\\s*(?:को\\s*)?(?:बोलो|bolo)\\s*(?:कि|ki|that)?[\\s,:;।\\-]*(.+)$",
                    RegexOption.IGNORE_CASE
                )
            )
            for (pattern in patterns) {
                val match = pattern.find(withoutWake) ?: continue
                val remainder = match.groupValues.getOrNull(1)
                    ?.trim(' ', ',', ':', ';', '-', '–', '—', '।')
                    .orEmpty()
                if (remainder.isNotBlank()) {
                    return ProviderDirectiveResult(
                        original = raw,
                        cleanedPrompt = remainder,
                        provider = provider
                    )
                }
            }
        }

        return ProviderDirectiveResult(
            original = raw,
            cleanedPrompt = withoutWake,
            provider = null
        )
    }
}
