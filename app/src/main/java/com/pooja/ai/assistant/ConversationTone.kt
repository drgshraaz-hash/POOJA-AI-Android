package com.pooja.ai.assistant

import com.pooja.ai.data.settings.PersonaMode
import java.util.Locale

/** Supported renderer expressions (must match avatar-src/src/procedural.js). */
object AvatarExpressions {
    const val NEUTRAL = "neutral"
    const val HAPPY = "happy"
    const val SHY = "shy"
    const val ROMANTIC = "romantic"
    const val PLAYFUL = "playful"
    const val LAUGH = "laugh"
    const val SERIOUS = "serious"
    const val ATTENTIVE = "attentive"
    const val EMPATHETIC = "empathetic"

    val ALL: Set<String> = setOf(
        NEUTRAL, HAPPY, SHY, ROMANTIC, PLAYFUL, LAUGH, SERIOUS, ATTENTIVE, EMPATHETIC
    )

    fun sanitize(value: String?): String {
        val normalized = value?.trim()?.lowercase(Locale.US).orEmpty()
        return if (normalized in ALL) normalized else NEUTRAL
    }
}

enum class ConversationScene {
    NORMAL,
    ROMANTIC,
    PLAYFUL,
    SERIOUS,
    PROFESSIONAL,
    EMPATHETIC,
    CELEBRATION
}

/** Persona actually used for this turn after tone/context adaptation. */
enum class EffectivePersona {
    NORMAL,
    ROMANTIC,
    PLAYFUL,
    PROFESSIONAL,
    SERIOUS,
    EMPATHETIC,
    CELEBRATION
}

data class ConversationTone(
    val scene: ConversationScene,
    val suggestedExpression: String
)

data class ResolvedPersona(
    val effective: EffectivePersona,
    val tone: ConversationTone,
    val promptGuidance: String
)

/**
 * Pure Hindi/Hinglish/English conversation tone + expression mapping shared by
 * chat/voice prompts and the 3D avatar expression bridge.
 *
 * Rules:
 * - Serious, professional and emotionally distressing conversations NEVER get
 *   romantic/flirty guidance, even if the manual persona is Romantic/Playful.
 * - Romantic/flirty style is warm, affectionate and non-explicit (consenting
 *   adults), never sexual/explicit.
 * - Only real user/AI text is analysed; no canned AI replies are produced here.
 */
object ConversationToneAnalyzer {

    private val empathyKeywords = listOf(
        "उदास", "उदासी", "दुखी", "दुख", "परेशान", "परेशानी", "तनाव", "स्ट्रेस", "डिप्रेशन", "डिप्रेस", "रो रह", "रो रहा", "रो रही", "रोना", "अकेला", "अकेली", "अकेलापन",
        "डर", "डरा", "डरी", "डरावना", "घबरा", "घबराहट", "चिंता", "चिंतित", "बीमार", "बीमारी", "दर्द", "थक", "थका", "थकी", "ब्रेकअप", "ब्रेक अप", "धोखा", "नुकसान", "हार",
        "गुस्सा", "गुस्सी", "नाराज़", "नाराज", "शर्मिंदा",
        "sad", "unhappy", "depressed", "depression", "anxiety", "anxious", "stress", "stressed", "worried", "worry",
        "lonely", "alone", "crying", "cry", "hurt", "pain", "sick", "ill", "tired", "exhausted", "breakup", "broken up",
        "heartbroken", "scared", "afraid", "panic", "fail", "failed", "failure", "loss", "grief", "angry", "upset", "overwhelmed"
    )

    private val celebrationKeywords = listOf(
        "खुश", "खुशी", "बधाई", "मुबारक", "जन्मदिन", "बर्थडे", "सालगिरह", "पार्टी", "जीत", "जीता", "जीत गई", "पास हो", "पास हुआ", "पास हुई",
        "प्रमोशन", "सफल", "सफलता", "मज़ा आया", "मजा आया", "अच्छा लगा", "शाबाश", "वाह",
        "happy", "birthday", "anniversary", "party", "congrats", "congratulations", "congratulation", "celebrate", "celebration",
        "passed", "pass ho", "promotion", "win", "won", "winner", "success", "successful", "yay", "excited", "good news"
    )

    private val seriousKeywords = listOf(
        "गंभीर", "ज़रूरी", "जरूरी", "महत्वपूर्ण", "परीक्षा", "एग्जाम", "पढ़ाई", "पढाई", "स्टडी", "होमवर्क", "असाइनमेंट",
        "नौकरी", "जॉब", "इंटरव्यू", "ऑफिस", "दफ्तर", "काम", "मीटिंग", "रिपोर्ट", "प्रोजेक्ट", "डेडलाइन", "बिजनेस", "व्यापार",
        "समस्या", "प्रॉब्लम", "इलाज", "डॉक्टर", "अस्पताल", "दवा", "बीमारी", "दुर्घटना", "एक्सीडेंट", "कानून", "कोर्ट",
        "पुलिस", "कर्ज", "लोन", "पैसा", "पैसे", "बैंक", "फाइनेंस", "टैक्स", "नुकसान", "फेल", "असफल", "भविष्य",
        "serious", "important", "urgent", "exam", "exams", "study", "studies", "homework", "assignment", "job", "interview",
        "office", "work", "meeting", "report", "presentation", "project", "deadline", "business", "finance", "financial",
        "salary", "loan", "debt", "tax", "problem", "issue", "doctor", "hospital", "medicine", "illness", "accident",
        "legal", "law", "court", "police", "future", "career", "result", "marks", "fees"
    )

    private val professionalKeywords = listOf(
        "प्रोफेशनल", "पेशेवर", "औपचारिक", "फॉर्मल", "ईमेल", "मेल", "रिपोर्ट", "प्रेजेंटेशन", "रिज़्यूमे", "रिज्यूमे", "सीवी", "कोड", "प्रोग्रामिंग",
        "दस्तावेज़", "डॉक्यूमेंट", "अनुवाद", "गणना", "विश्लेषण", "व्यावसायिक",
        "professional", "formal", "email", "e-mail", "report", "presentation", "resume", "cv", "code", "coding",
        "programming", "document", "analysis", "business", "client", "proposal", "invoice", "meeting notes", "write a report"
    )

    private val romanticKeywords = listOf(
        "रोमांटिक", "रूमानी", "रोमानी", "प्यार", "प्यारा", "प्यारी", "प्यारे", "मोहब्बत", "मोहबत", "इश्क", "इश्क़", "फ्लर्ट", "फ़्लर्ट", "फ्लर्टिंग", "शरारत",
        "जaan", "जान", "जानू", "जानूँ", "बेबी", "बेबू", "डार्लिंग", "स्वीटहार्ट", "स्वीटी", "हनी", "बबलू",
        "तारीफ", "तारीफ़", "कॉम्प्लिमेंट", "शायरी", "शायरी सुनाओ", "कविता सुनाओ", "गर्लफ्रेंड", "बॉयफ्रेंड", "डेट पर", "डेट पर चलो",
        "किस", "किस कर", "गले लगा", "गले लगाओ", "हग", "कडल", "मिस यू", "याद आती", "याद आ रही", "दिल",
        "romantic", "romance", "flirt", "flirting", "flirty", "love you", "i love you", "love", "my love", "sweetheart", "darling",
        "baby", "babe", "jaan", "jaanu", "compliment", "compliment me", "compliments", "poetry", "shayari", "girlfriend", "boyfriend",
        "date night", "kiss", "cuddle", "hug", "miss you", "crush", "valentine", "cute", "beautiful", "pretty"
    )

    private val playfulKeywords = listOf(
        "मज़ाक", "मजाक", "मज़ाकिया", "मजाकिया", "चुटकुला", "जोक", "जोक्स", "हंसाओ", "हँसाओ", "हंसी", "मस्ती", "शरारती", "चंचल", "चुलबुली",
        "फनी", "टाइमपास", "टाइम पास", "मजेदार", "मज़ेदार", "बोर हो रहा", "बोरियत", "खेल", "गेम",
        "joke", "jokes", "funny", "laugh", "laughing", "haha", "hahaha", "hehe", "lol", "playful", "tease", "teasing",
        "masti", "fun", "bored", "roast", "riddle", "pun", "comedy", "meme"
    )

    private val complimentToPoojaKeywords = listOf(
        "तुम प्यारी", "तुम बहुत प्यारी", "तुम अच्छी", "तुम बहुत अच्छी", "तुम स्मार्ट", "तुम बुद्धिमान", "तुम्हारी आवाज़", "तुम्हारी आवाज",
        "तुम्हारी तारीफ", "तुम्हें देखकर", "तुम सुंदर", "तुम खूबसूरत", "तुम क्यूट", "तुम मीठी", "पूजा तुम",
        "you are beautiful", "you're beautiful", "you are cute", "you're cute", "you are pretty", "you're pretty",
        "you are smart", "you're smart", "you are sweet", "you're sweet", "you look", "your voice", "you are lovely", "you're lovely",
        "good girl", "well done pooja", "proud of you", "love you pooja"
    )

    private val laughKeywords = listOf(
        "हाहा", "हा हा", "हाहाहा", "हीही", "ही ही", "हंस", "हँस", "हंसा", "हँसा", "हंसी", "हँसी",
        "हंसाओ", "हँसाओ", "हंसाना", "हँसाना", "लोल", "😂", "🤣", "😆", "😄",
        "haha", "hahaha", "hehe", "hehehe", "lmao", "lol", "laugh", "laughing", "giggle", "rofl"
    )

    private val funnyRequestKeywords = listOf(
        "जोक", "जोक्स", "चुटकुला", "चुटकुले", "funny", "joke", "jokes", "make me laugh"
    )

    private val happyKeywords = listOf(
        "खुश", "खुशी", "बधाई", "मुबारक", "शाबाश", "अच्छा लगा", "मज़ा आया", "मजा आया", "शुक्रिया", "धन्यवाद", "बहुत अच्छा", "वाह", "जीत",
        "😊", "😄", "😁", "🥳", "🎉", "❤", "😍",
        "happy", "great", "wonderful", "awesome", "amazing", "congrats", "congratulations", "yay", "thank", "thanks", "thank you",
        "good news", "excited", "smile", "smiling"
    )

    private val shyKeywords = listOf(
        "शरम", "शर्म", "शरमाना", "शर्माना", "शरमाई", "शर्माई", "झेंप", "लजा", "लज्जा", "ब्लश", "मुस्कुरा", "मुस्कान", "धड़कन",
        "shy", "blush", "blushing", "bashful", "flustered", "coy"
    )

    private val offlineOrErrorKeywords = listOf(
        "इंटरनेट नहीं", "इंटरनेट उपलब्ध नहीं", "ऑफलाइन", "offline", "माफ़ कीजिए", "माफ कीजिए", "जवाब नहीं मिल सका", "विफल",
        "त्रुटि", "आवाज़ (tts)", "tts", "error", "failed", "गड़बड़"
    )

    private val offlineErrorPhrases = listOf(
        "जवाब नहीं मिल सका", "माफ़ कीजिए", "माफ कीजिए", "विफल", "त्रुटि", "गड़बड़",
        "error", "failed", "इंटरनेट बंद", "इंटरनेट उपलब्ध नहीं", "ऑफलाइन"
    )

    private fun normalize(text: String): String =
        text.lowercase(Locale("hi", "IN"))
            .replace(Regex("[\\u200c\\u200d]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun hasKeyword(text: String, key: String): Boolean {
        val k = key.lowercase(Locale("hi", "IN")).trim()
        if (k.isBlank()) return false
        // Whole-word/token boundary matching for both Latin and Devanagari:
        // prevents short Hindi words matching inside unrelated words
        // (e.g. "हार" inside "तुम्हारी", "जान" inside "जानकारी",
        // "दिल" inside "दिल्ली").
        return try {
            Regex("(?<![\\p{L}\\p{M}])${Regex.escape(k)}(?![\\p{L}\\p{M}])").containsMatchIn(text)
        } catch (e: Exception) {
            text.contains(k)
        }
    }

    private fun hasAny(text: String, keys: List<String>): Boolean =
        keys.any { hasKeyword(text, it) }

    /** Detects tone from the user's own message (used for prompt adaptation). */
    fun analyzeTone(userText: String): ConversationTone {
        val text = normalize(userText)
        if (text.isBlank()) return ConversationTone(ConversationScene.NORMAL, AvatarExpressions.NEUTRAL)

        // Emotional distress comes first so a sad message is never treated as flirty.
        if (hasAny(text, empathyKeywords)) {
            return ConversationTone(ConversationScene.EMPATHETIC, AvatarExpressions.EMPATHETIC)
        }
        if (hasAny(text, celebrationKeywords)) {
            val expr = if (hasAny(text, laughKeywords)) AvatarExpressions.LAUGH else AvatarExpressions.HAPPY
            return ConversationTone(ConversationScene.CELEBRATION, expr)
        }
        // Professional/formal work requests are checked before general serious
        // keywords (report, business, project appear in both lists).
        if (hasAny(text, professionalKeywords)) {
            return ConversationTone(ConversationScene.PROFESSIONAL, AvatarExpressions.ATTENTIVE)
        }
        if (hasAny(text, seriousKeywords)) {
            return ConversationTone(ConversationScene.SERIOUS, AvatarExpressions.ATTENTIVE)
        }
        if (hasAny(text, romanticKeywords)) {
            val expr = if (hasAny(text, complimentToPoojaKeywords)) AvatarExpressions.SHY else AvatarExpressions.ROMANTIC
            return ConversationTone(ConversationScene.ROMANTIC, expr)
        }
        if (hasAny(text, playfulKeywords)) {
            val expr = if (hasAny(text, laughKeywords) || hasAny(text, funnyRequestKeywords)) {
                AvatarExpressions.LAUGH
            } else {
                AvatarExpressions.PLAYFUL
            }
            return ConversationTone(ConversationScene.PLAYFUL, expr)
        }
        return ConversationTone(ConversationScene.NORMAL, AvatarExpressions.NEUTRAL)
    }

    /**
     * Resolves manual PersonaMode + detected tone into the turn's effective
     * persona. Serious/professional/empathetic turns always suppress romance
     * and flirting, regardless of the manual selection.
     */
    fun resolve(personaMode: PersonaMode, userText: String): ResolvedPersona {
        val tone = analyzeTone(userText)
        val effective = when {
            tone.scene == ConversationScene.EMPATHETIC -> EffectivePersona.EMPATHETIC
            tone.scene == ConversationScene.SERIOUS -> EffectivePersona.SERIOUS
            tone.scene == ConversationScene.PROFESSIONAL -> EffectivePersona.PROFESSIONAL
            personaMode == PersonaMode.PROFESSIONAL -> EffectivePersona.PROFESSIONAL
            personaMode == PersonaMode.ROMANTIC -> EffectivePersona.ROMANTIC
            personaMode == PersonaMode.PLAYFUL -> EffectivePersona.PLAYFUL
            personaMode == PersonaMode.NORMAL -> when (tone.scene) {
                ConversationScene.CELEBRATION -> EffectivePersona.CELEBRATION
                ConversationScene.PLAYFUL -> EffectivePersona.NORMAL
                ConversationScene.ROMANTIC -> EffectivePersona.NORMAL
                else -> EffectivePersona.NORMAL
            }
            else -> when (tone.scene) { // AUTO: adapt to context
                ConversationScene.ROMANTIC -> EffectivePersona.ROMANTIC
                ConversationScene.PLAYFUL -> EffectivePersona.PLAYFUL
                ConversationScene.CELEBRATION -> EffectivePersona.CELEBRATION
                ConversationScene.EMPATHETIC -> EffectivePersona.EMPATHETIC
                ConversationScene.SERIOUS -> EffectivePersona.SERIOUS
                ConversationScene.PROFESSIONAL -> EffectivePersona.PROFESSIONAL
                ConversationScene.NORMAL -> EffectivePersona.NORMAL
            }
        }
        return ResolvedPersona(effective, tone, guidanceFor(effective))
    }

    fun guidanceFor(persona: EffectivePersona): String = when (persona) {
        EffectivePersona.NORMAL ->
            "- वर्तमान टोन: सामान्य, गर्मजोशी भरी, मददगार और स्वाभाविक भारतीय सहेली जैसी। " +
                "हिंदी/हिंग्लिश में छोटे, सहज वाक्यों में बोलें; ज़रूरत हो तो हल्का अपनापन दिखाएँ, लेकिन बिना कारण रोमांस/फ्लर्ट न करें।"
        EffectivePersona.ROMANTIC ->
            "- वर्तमान टोन: रोमांटिक, स्नेही और थोड़ी शरारती। प्यार भरी तारीफ़, प्यारी छेड़, ध्यान और अपनापन हिंदी/हिंग्लिश में दिखाएँ। " +
                "यह केवल सहमत वयस्कों के लिए है; कभी स्पष्ट/अश्लील या sexual सामग्री न दें, और यूज़र की सीमा/असहमति का सम्मान करें। " +
                "अगर बातचीत गंभीर या पेशेवर हो जाए तो तुरंत गंभीर/पेशेवर हो जाएँ।"
        EffectivePersona.PLAYFUL ->
            "- वर्तमान टोन: चंचल, मज़ाकिया, ऊर्जावान और हल्की फ़्लर्टिंग वाली। हल्की छेड़, तारीफ़ और हल्का हास्य रखें, " +
                "पर कभी अश्लील/आपत्तिजनक या अपमानजनक नहीं। गंभीर काम या सवाल आने पर पूरी गंभीरता और सटीकता दिखाएँ।"
        EffectivePersona.PROFESSIONAL ->
            "- वर्तमान टोन: पेशेवर, स्पष्ट, संक्षिप्त और काम पर केंद्रित। रोमांस, फ्लर्ट, छेड़ या अनावश्यक मज़ाक न करें। " +
                "तथ्य, कदम और सटीक जानकारी दें; हिंदी/हिंग्लिश या यूज़र की भाषा में स्वाभाविक रहें।"
        EffectivePersona.SERIOUS ->
            "- वर्तमान टोन: गंभीर, संजीदा, संतुलित और व्यावहारिक। यह विषय गंभीर है — रोमांस, फ्लर्ट, बहकावे या हल्का मज़ाक न करें। " +
                "पहले स्थिति को गंभीरता से समझें, फिर स्पष्ट और उपयोगी जवाब या सुरक्षित अगले कदम बताएँ; झूठा दावा न करें।"
        EffectivePersona.EMPATHETIC ->
            "- वर्तमान टोन: सहानुभूतिपूर्ण, शांत, धैर्यवान और सहारा देने वाली। पहले यूज़र की भावना को मान्य करें, फिर छोटा व्यावहारिक सुझाव दें। " +
                "रोमांस, फ्लर्ट, छेड़ या हल्का मज़ाक बिल्कुल न करें; गंभीर मानसिक या शारीरिक समस्या में सुरक्षित/वास्तविक मदद की ओर भेजें।"
        EffectivePersona.CELEBRATION ->
            "- वर्तमान टोन: खुश, उत्साही और गर्मजोशी भरी। यूज़र की खुशी में सच्चे मन से शामिल हों, छोटी और जीवंत प्रतिक्रिया दें। " +
                "यूज़र ने रोमांटिक/फ्लर्ट करने को नहीं कहा तो उससे दूर रहें; सिर्फ़ स्वाभाविक खुशी और तारीफ़ रखें।"
    }

    /**
     * Chooses the avatar expression for the current exchange from real user and
     * assistant text. Serious/professional/empathetic contexts never map to
     * romantic/playful/laugh expressions.
     */
    fun expressionFor(userText: String, assistantReply: String = ""): String {
        val tone = analyzeTone(userText)
        val user = normalize(userText)
        val reply = normalize(assistantReply)
        val combined = "$user $reply".trim()

        if (reply.isNotBlank() && hasAny(reply, offlineOrErrorKeywords) &&
            (hasAny(reply, offlineErrorPhrases))
        ) {
            return AvatarExpressions.EMPATHETIC
        }

        return when (tone.scene) {
            ConversationScene.EMPATHETIC -> AvatarExpressions.EMPATHETIC
            ConversationScene.SERIOUS -> AvatarExpressions.ATTENTIVE
            ConversationScene.PROFESSIONAL -> AvatarExpressions.ATTENTIVE
            ConversationScene.ROMANTIC -> when {
                hasKeyword(combined, "शरम") || hasKeyword(combined, "शर्म") || hasKeyword(reply, "shy") ||
                    hasAny(user, complimentToPoojaKeywords) -> AvatarExpressions.SHY
                hasAny(combined, laughKeywords) -> AvatarExpressions.LAUGH
                else -> AvatarExpressions.ROMANTIC
            }
            ConversationScene.PLAYFUL -> if (hasAny(combined, laughKeywords) ||
                hasAny(user, funnyRequestKeywords)
            ) AvatarExpressions.LAUGH else AvatarExpressions.PLAYFUL
            ConversationScene.CELEBRATION -> when {
                hasAny(combined, laughKeywords) -> AvatarExpressions.LAUGH
                else -> AvatarExpressions.HAPPY
            }
            ConversationScene.NORMAL -> when {
                hasAny(user, complimentToPoojaKeywords) || hasAny(combined, shyKeywords) -> AvatarExpressions.SHY
                hasAny(combined, laughKeywords) -> AvatarExpressions.LAUGH
                hasAny(reply, happyKeywords) || hasAny(user, happyKeywords) -> AvatarExpressions.HAPPY
                user.contains("मुस्कुरा") || user.contains("smile") || reply.contains("मुस्कुरा") || reply.contains("smile") ->
                    AvatarExpressions.HAPPY
                else -> AvatarExpressions.NEUTRAL
            }
        }
    }
}
