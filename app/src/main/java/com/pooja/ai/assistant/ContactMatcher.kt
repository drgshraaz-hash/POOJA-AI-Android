package com.pooja.ai.assistant

import java.util.Locale

/** One phone row as returned by Android's ContactsContract.Phone provider. */
data class ContactPhoneRow(
    val contactId: Long,
    val displayName: String,
    val number: String
)

/** Outcome of resolving a spoken/typed contact name against real device contacts. */
sealed class ContactResolution {
    data class None(val message: String = "") : ContactResolution()
    data class Unique(
        val contactId: Long,
        val displayName: String,
        val number: String
    ) : ContactResolution()
    data class Ambiguous(
        val options: List<Pair<String, String>>,
        val reason: String
    ) : ContactResolution()
}

/**
 * Pure contact matching shared by the command processor and JVM tests.
 *
 * Design rules:
 * - Exact full-name matches always win over partial/prefix matches.
 * - Every query token must be present (as a token/prefix) before a contact is
 *   considered — weak substring matches like "ram" in "Sharma" are rejected.
 * - Duplicate contact names, multiple contacts with the same score, or a
 *   contact with multiple eligible numbers all return [ContactResolution.Ambiguous]
 *   so the assistant never guesses and calls the wrong person.
 * - Devanagari names are transliterated to a compact phonetic Latin form so
 *   "राहुल" and "Rahul" can match the same stored contact.
 * - Emergency numbers are never auto-called.
 */
object ContactMatcher {

    private val EMERGENCY_NUMBERS = setOf(
        "100", "101", "102", "108", "1090", "112", "122", "911", "1990", "1991"
    )

    private val DEVANAGARI_CONSONANTS = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        'ळ' to "l"
    )

    private val DEVANAGARI_VOWELS = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo",
        'ऋ' to "ri", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
        'ऑ' to "o", 'ऍ' to "e", 'ऎ' to "e", 'ऒ' to "o"
    )

    private val DEVANAGARI_MATRAS = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u",
        'ृ' to "ri", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
        'ॉ' to "o", 'ॅ' to "e", 'ॆ' to "e", 'ॊ' to "o"
    )

    private val COMMON_ALIASES = mapOf(
        "mummy" to "mami", "mommy" to "mami", "mom" to "mami", "mumma" to "mama",
        "mum" to "mami", "maa" to "ma", "mother" to "mami",
        "papa" to "papa", "father" to "papa", "pitaji" to "pitaji",
        "didi" to "didi", "sister" to "didi", "bhaiya" to "bhaiya",
        "bhai" to "bhai", "brother" to "bhaiya"
    )

    fun normalizeNumber(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        return when {
            digits.length > 10 && digits.startsWith("0091") -> digits.takeLast(10)
            digits.length > 10 && digits.startsWith("91") -> digits.takeLast(10)
            digits.length == 11 && digits.startsWith("0") -> digits.takeLast(10)
            else -> digits
        }
    }

    fun isEmergencyNumber(raw: String): Boolean {
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return false
        val normalized = normalizeNumber(raw)
        if (digits in EMERGENCY_NUMBERS || normalized in EMERGENCY_NUMBERS) return true
        // Common short Indian emergency numbers with prefixes such as +91 112.
        return digits.takeLast(3) in setOf("100", "101", "102", "108", "112") &&
            (digits.length <= 3 || digits.startsWith("91") || digits.startsWith("0"))
    }

    /** Transliterates Devanagari text into a rough phonetic Latin representation. */
    fun transliterateDevanagari(input: String): String {
        val sb = StringBuilder(input.length * 2)
        var pendingInherent = false
        for (ch in input) {
            when {
                ch in DEVANAGARI_CONSONANTS -> {
                    if (pendingInherent) sb.append('a')
                    sb.append(DEVANAGARI_CONSONANTS.getValue(ch))
                    pendingInherent = true
                }
                ch == '्' || ch == '\u094D' -> {
                    pendingInherent = false
                }
                ch in DEVANAGARI_MATRAS -> {
                    pendingInherent = false
                    val vowel = DEVANAGARI_MATRAS.getValue(ch)
                    sb.append(vowel)
                }
                ch in DEVANAGARI_VOWELS -> {
                    if (pendingInherent) sb.append('a')
                    pendingInherent = false
                    sb.append(DEVANAGARI_VOWELS.getValue(ch))
                }
                ch == 'ं' || ch == 'ँ' -> {
                    if (pendingInherent) {
                        sb.append('a')
                        pendingInherent = false
                    }
                    sb.append('n')
                }
                ch == 'ः' || ch == 'ऽ' -> {
                    if (pendingInherent) {
                        sb.append('a')
                        pendingInherent = false
                    }
                    if (ch == 'ः') sb.append('h')
                }
                else -> {
                    // Word boundary / punctuation: drop the implicit final schwa
                    // so "राहुल" -> "rahul" matches English "Rahul".
                    if (pendingInherent) {
                        pendingInherent = false
                        if (ch.isLetterOrDigit()) sb.append('a')
                    }
                    sb.append(ch)
                }
            }
        }
        // A trailing inherent schwa is typically silent in Hindi names.
        return sb.toString()
    }

    private fun foldSpelling(value: String): String {
        var out = value
            .replace("aa", "a")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("ou", "u")
            .replace("ph", "f")
            .replace("ee", "i")
        // Common Hindi-to-English spelling variants.
        out = out.replace("v", "v")
        return COMMON_ALIASES[out] ?: out
    }

    /** Normalizes a name into a lower-case, punctuation-free phonetic Latin token string. */
    fun normalizeName(raw: String): String {
        val lowered = raw.lowercase(Locale.ROOT)
            .replace('\u200c', ' ')
            .replace('\u200d', ' ')
            .replace('ॐ', ' ')
        val transliterated = if (lowered.any { it.code in 0x0900..0x097F }) {
            transliterateDevanagari(lowered)
        } else {
            lowered
        }
        val tokens = transliterated
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .split(' ')
            .filter { it.isNotBlank() }
            .map { foldSpelling(it) }
        return tokens.joinToString(" ")
    }

    private fun score(queryNorm: String, candidateNorm: String): Int {
        if (queryNorm.isBlank() || candidateNorm.isBlank()) return 0
        if (queryNorm == candidateNorm) return 100
        val qTokens = queryNorm.split(' ').filter { it.isNotBlank() }
        val cTokens = candidateNorm.split(' ').filter { it.isNotBlank() }
        if (qTokens.isEmpty() || cTokens.isEmpty()) return 0
        if (qTokens.all { q -> cTokens.any { it == q } }) {
            return 85 + qTokens.size
        }
        if (qTokens.all { q -> q.length >= 3 && cTokens.any { it.startsWith(q) } }) {
            return 72 + qTokens.size
        }
        if (qTokens.size == 1) {
            val q = qTokens.first()
            if (q.length >= 3 && cTokens.first().startsWith(q)) return 66
        }
        return 0
    }

    private fun groupRows(rows: List<ContactPhoneRow>): List<ContactRecord> {
        val grouped = LinkedHashMap<Long, ContactRecord>()
        for (row in rows) {
            val name = row.displayName.trim()
            val number = row.number.trim()
            if (name.isBlank() || normalizeNumber(number).length < 3) continue
            val id = if (row.contactId > 0L) row.contactId else -(normalizeName(name).hashCode().toLong())
            val existing = grouped[id]
            if (existing == null) {
                grouped[id] = ContactRecord(
                    contactId = id,
                    displayName = name,
                    normalizedName = normalizeName(name),
                    numbers = listOf(number)
                )
            } else {
                val numberKey = normalizeNumber(number)
                if (existing.numbers.none { normalizeNumber(it) == numberKey }) {
                    grouped[id] = existing.copy(numbers = existing.numbers + number)
                }
            }
        }
        return grouped.values.toList()
    }

    data class ContactRecord(
        val contactId: Long,
        val displayName: String,
        val normalizedName: String,
        val numbers: List<String>
    )

    /** Resolves a normalized query against contact phone rows. */
    fun resolve(rawQuery: String, rows: List<ContactPhoneRow>): ContactResolution {
        val queryNorm = normalizeName(rawQuery)
        if (queryNorm.isBlank()) return ContactResolution.None("नाम खाली है।")
        val contacts = groupRows(rows)
        if (contacts.isEmpty()) return ContactResolution.None("कोई contact नहीं मिला।")

        val scored = contacts.mapNotNull { contact ->
            val score = score(queryNorm, contact.normalizedName)
            if (score > 0) contact to score else null
        }
        if (scored.isEmpty()) return ContactResolution.None("'$rawQuery' नाम का कोई contact नहीं मिला।")

        val topScore = scored.maxOf { it.second }
        val topContacts = scored.filter { it.second == topScore }.map { it.first }
        val options = topContacts.flatMap { contact ->
            contact.numbers.map { number -> contact.displayName to number }
        }.distinctBy { it.second.filter { ch -> ch.isDigit() } }

        if (options.isEmpty()) {
            return ContactResolution.None("'$rawQuery' के लिए कोई फ़ोन नंबर नहीं मिला।")
        }
        if (topContacts.size == 1 && topContacts.first().numbers.size == 1) {
            val contact = topContacts.first()
            return ContactResolution.Unique(
                contactId = contact.contactId,
                displayName = contact.displayName,
                number = contact.numbers.first()
            )
        }
        val reason = when {
            topContacts.size > 1 -> "multiple_contacts"
            else -> "multiple_numbers"
        }
        return ContactResolution.Ambiguous(options = options.take(8), reason = reason)
    }

    /** All eligible normalized numbers of one contact, for tests/diagnostics. */
    fun matchingContacts(rawQuery: String, rows: List<ContactPhoneRow>): List<ContactRecord> {
        val queryNorm = normalizeName(rawQuery)
        if (queryNorm.isBlank()) return emptyList()
        return groupRows(rows).mapNotNull { contact ->
            if (score(queryNorm, contact.normalizedName) > 0) contact else null
        }
    }
}
