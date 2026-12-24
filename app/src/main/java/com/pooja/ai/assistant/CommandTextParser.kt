package com.pooja.ai.assistant

import java.util.Locale

/**
 * Pure text parsing helpers shared by phone/contact commands. Kept free of
 * Android framework calls so JVM tests can verify contact-name extraction,
 * direct number parsing and duplicate-contact disambiguation.
 */
object CommandTextParser {

    private val PHONE_REGEX = Regex(
        "(?<!\\d)(?:\\+?91[\\s-]?)?[6-9](?:[\\s-]?\\d){9}(?!\\d)" +
            "|(?<!\\d)\\+?\\d(?:[\\s-]?\\d){9,12}(?!\\d)"
    )

    private val KO_PARTICLE = Regex("\\s+को(?=\\s|$)")

    private val RECIPIENT_FILLER_WORDS = listOf(
        "पूजा", "pooja", "मेरी", "मेरे", "मेरा", "मुझे", "जरा",
        "please", "प्लीज़", "फोन", "phone", "कॉल", "call", "डायल", "dial",
        "लगाओ", "लगा", "करो", "कर", "दो", "मैसेज", "मेसेज", "message", "sms",
        "whatsapp", "व्हाट्सएप", "वाट्सएप", "भेजो", "भेज", "पर", "पे", "को",
        "कि", "that", "लिखो", "draft", "open", "खोलो", "to"
    ).map { word ->
        Regex(
            "(?<![\\p{L}\\p{M}])${Regex.escape(word)}(?![\\p{L}\\p{M}])",
            RegexOption.IGNORE_CASE
        )
    }

    /**
     * Extracts a direct phone number from natural text, tolerating optional
     * +91 / spaces / hyphens (e.g. "98765 43210", "+91-98765-43210").
     */
    fun findPhoneNumberInMessage(text: String): String? {
        val raw = PHONE_REGEX.find(text)?.value ?: return null
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                if (ch.isDigit() || ch == '+') append(ch)
            }
        }
        return cleaned.takeIf { candidate -> candidate.any { it.isDigit() } }
    }

    /**
     * Extracts the recipient name without corrupting names that happen to contain
     * command substrings (e.g. "कोमल", "करन", "परवीन"). Filler/command words are
     * only removed when they appear as whole tokens, never inside a name.
     */
    fun extractRecipientName(text: String): String {
        var result = text.trim()
        val ko = KO_PARTICLE.find(result)
        if (ko != null) {
            result = result.substring(0, ko.range.first)
        }
        for (pattern in RECIPIENT_FILLER_WORDS) {
            result = pattern.replace(result, " ")
        }
        return result.replace(Regex("\\s+"), " ").trim(' ', ',', '.', '।', '-')
    }

    fun normalizeName(value: String): String =
        value.lowercase(Locale("hi", "IN")).replace(Regex("[\\s\\-_.()]+"), " ").trim()

    /** Resolves a spoken duplicate-contact answer by ordinal, phone digits or name. */
    fun resolveContactChoice(t: String, options: List<Pair<String, String>>): Pair<String, String>? {
        if (options.isEmpty()) return null
        val digits = t.filter { it.isDigit() }
        if (digits.length >= 4) {
            options.firstOrNull { option ->
                val optionDigits = option.second.filter { it.isDigit() }
                optionDigits.isNotEmpty() && (
                    optionDigits.endsWith(digits.takeLast(10)) ||
                        digits.endsWith(optionDigits.takeLast(10))
                    )
            }?.let { return it }
        }
        val ordinals = listOf(
            listOf("पहला", "पहली", "पहले", "first", "1"),
            listOf("दूसरा", "दूसरी", "दूसरे", "second", "2"),
            listOf("तीसरा", "तीसरी", "तीसरे", "third", "3"),
            listOf("चौथा", "चौथी", "चौथे", "fourth", "4"),
            listOf("पांचवां", "पांचवा", "fifth", "5"),
            listOf("छठा", "छठी", "sixth", "6")
        )
        val tokens = t.split(" ").filter { it.isNotBlank() }
        for (i in options.indices) {
            if (i < ordinals.size && ordinals[i].any { word -> t == word || tokens.contains(word) }) {
                return options[i]
            }
        }
        // Match by contact name spoken in the answer.
        var best: Pair<String, String>? = null
        var bestScore = 0
        for (option in options) {
            val optionName = normalizeName(option.first)
            if (optionName.isBlank()) continue
            val score = when {
                t.contains(optionName) -> optionName.length + 10
                optionName.contains(t) && t.length >= 2 -> t.length
                else -> tokens.count { token ->
                    token.length >= 2 && optionName.split(" ").any { it == token || it.contains(token) }
                }
            }
            if (score > bestScore) {
                bestScore = score
                best = option
            }
        }
        return if (bestScore > 0) best else null
    }
}
