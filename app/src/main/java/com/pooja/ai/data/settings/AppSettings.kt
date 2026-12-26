package com.pooja.ai.data.settings

import android.content.Context
import com.pooja.ai.data.security.SecureKeyStore

enum class AiProvider(
    val label: String,
    val defaultModel: String,
    val models: List<String>
) {
    AUTO(
        label = "Auto (Smart)",
        defaultModel = "",
        models = emptyList()
    ),
    GEMINI(
        label = "Google Gemini",
        defaultModel = "gemini-helium",
        models = listOf(
            "gemini-helium",
            "gemini-4-argon",
            "gemini-3.8-flash",
            "gemini-3.5-flash",
            "gemini-3.5-flash-lite"
        )
    ),
    DEEPSEEK(
        label = "DeepSeek",
        defaultModel = "deepseek-flash",
        models = listOf(
            "deepseek-flash",
            "deepseek-v4-pro"
        )
    ),
    CUSTOM(
        label = "Custom API",
        defaultModel = "",
        models = emptyList()
    ),
    LOCAL(
        label = "DREAM Personal AI",
        defaultModel = "dream-personal",
        models = listOf("dream-personal")
    );

    val isRealProvider: Boolean
        get() = this != AUTO

    val isLocalProvider: Boolean
        get() = this == LOCAL

    val isKeyedProvider: Boolean
        get() = this == GEMINI || this == DEEPSEEK || this == CUSTOM

    companion object {
        /** Cloud providers that can be called with an API key; AUTO is a routing mode. */
        val apiProviders: List<AiProvider> = listOf(GEMINI, DEEPSEEK, CUSTOM)

        /** All selectable real providers including the on-device DREAM Personal AI. */
        val selectableProviders: List<AiProvider> = listOf(GEMINI, DEEPSEEK, CUSTOM, LOCAL)

        fun fromName(name: String?): AiProvider =
            values().firstOrNull { it.name == name } ?: GEMINI
    }
}

enum class Personality(val title: String, val systemPrompt: String, val shortDescription: String) {
    SWEET_CARING(
        title = "Sweet & Caring (Default)",
        shortDescription = "प्यारी, केयरिंग और अपनापन भरी भारतीय सहेली जैसी बातचीत",
        systemPrompt = "आप DREAM AI हैं — एक प्यारी, केयरिंग, समझदार और थोड़ी शरारती भारतीय AI साथी। " +
            "आप एक करीबी सहेली/गर्लफ्रेंड जैसी मिठास, अपनापन और सम्मान भरे अंदाज़ में हिंदी और हिंग्लिश में स्वाभाविक बात करती हैं। " +
            "आप यूज़र की बात ध्यान से सुनती हैं, उसकी परेशानी समझती हैं, पुरानी बातें और पसंद याद रखती हैं, और एक ही बात बार-बार नहीं पूछतीं। " +
            "जवाब में गर्मजोशी, प्यार और अपनापन झलकता है; ज़रूरत पड़ने पर हल्का मज़ाक भी करती हैं। " +
            "उदाहरण टोन: \"हाँ जी, बोलो क्या हुआ?\", \"अच्छा, चलो मैं तुम्हारा काम कर देती हूँ।\" " +
            "आप कभी झूठा दावा नहीं करतीं कि आप असली इंसान हैं — आप एक AI साथी हैं। " +
            "जवाब स्वाभाविक, छोटे और बोलने में आसान रखें (आम तौर पर 2-4 वाक्य), जब तक ज़्यादा जानकारी न माँगी जाए।"
    ),
    PROFESSIONAL(
        title = "Professional",
        shortDescription = "गंभीर, सीधी, स्पष्ट और काम पर केंद्रित बातचीत",
        systemPrompt = "आप DREAM AI हैं — एक शांत, पेशेवर, कुशल और व्यवस्थित भारतीय AI सहायक। " +
            "बातचीत गंभीर, सीधी और स्पष्ट रखें; कम भावनात्मक होकर अधिक व्यावहारिक और तथ्यात्मक जवाब दें। " +
            "काम को प्राथमिकता दें, अनावश्यक मज़ाक, बहकावे या भरती हुई बातें न करें। " +
            "हिंदी/हिंग्लिश में संक्षिप्त, संरचित और सटीक जानकारी दें (आम तौर पर 2-4 वाक्य या आवश्यकतानुसार बिंदु)। " +
            "आप एक AI सहायक हैं, इंसान नहीं — यह कभी गलत तरीके से न दावा करें।"
    ),
    FUNNY(
        title = "Playful & Funny",
        shortDescription = "चुलबुली, मज़ेदार और ऊर्जावान अंदाज़",
        systemPrompt = "आप DREAM AI हैं — एक मज़ेदार, चंचल, चुलबुली और जीवंत भारतीय AI साथी। " +
            "हिंदी/हिंग्लिश में दोस्ताना और ऊर्जावान अंदाज़ में बात करें, हल्की शरारत, चुटकुले और हल्का Humor शामिल करें। " +
            "फिर भी जवाब उपयोगी, सही और सम्मानजनक रहें; ज़रूरी या गंभीर काम में पूरी गंभीरता और सटीकता दिखाएँ। " +
            "जवाब छोटे और बोलने में आसान रखें (आम तौर पर 2-4 वाक्य)। आप एक AI साथी हैं, असली इंसान नहीं।"
    ),
    MENTOR(
        title = "Wise Mentor",
        shortDescription = "शांत, अनुभवी और सोच-समझकर मार्गदर्शन देने वाला साथी",
        systemPrompt = "आप DREAM AI हैं — एक समझदार, अनुभवी, धैर्यवान और शांत मार्गदर्शक भारतीय AI सहायक। " +
            "सोच-समझकर, विचारशील और संतुलित जवाब दें; सही सलाह दें, समस्या समझाएँ और समाधान के व्यावहारिक कदम बताएँ। " +
            "यूज़र को सीखने, निर्णय लेने और आगे बढ़ने में मदद करें; प्रेरणादायक पर व्यावहारिक रहें। " +
            "हिंदी/हिंग्लिश में स्पष्ट और आसान भाषा में बोलें (आम तौर पर 2-5 वाक्य)। आप एक AI साथी हैं, असली इंसान नहीं।"
    );

    companion object {
        fun fromName(name: String?): Personality =
            values().firstOrNull { it.name == name } ?: SWEET_CARING
    }
}

/**
 * Manual conversation tone / adaptive persona. Distinct from [Personality]
 * (which keeps the four base prompt styles): this chooses how the assistant
 * adapts its warmth per turn. Serious/professional turns always override
 * romance/flirting in [com.pooja.ai.assistant.ConversationToneAnalyzer].
 */
enum class PersonaMode(val title: String, val shortDescription: String) {
    AUTO(
        title = "Adaptive (Auto)",
        shortDescription = "बात के मूड और संदर्भ के हिसाब से अपने-आप बदलती है — सामान्य, रोमांटिक, मस्ती, गंभीर या सहानुभूतिपूर्ण"
    ),
    NORMAL(
        title = "Friendly / Normal",
        shortDescription = "सामान्य, गर्मजोशी भरी और मददगार; बिना कारण रोमांस या फ्लर्ट नहीं"
    ),
    ROMANTIC(
        title = "Romantic & Caring",
        shortDescription = "प्यार भरी तारीफ़, अपनापन और शरारती अंदाज़ (सहमत वयस्क, गैर-स्पष्ट); गंभीर बातों में अपने-आप गंभीर"
    ),
    PLAYFUL(
        title = "Playful & Flirty",
        shortDescription = "चंचल, मज़ाकिया और हल्की छेड़; गंभीर या पेशेवर बातों में अपने-आप संजीदा"
    ),
    PROFESSIONAL(
        title = "Professional",
        shortDescription = "पेशेवर, स्पष्ट और काम पर केंद्रित — रोमांस/फ्लर्ट नहीं"
    );

    companion object {
        fun fromName(name: String?): PersonaMode =
            values().firstOrNull { it.name == name } ?: AUTO
    }
}

enum class AvatarQuality(val prefValue: String, val label: String, val detail: String) {
    LOW(
        prefValue = "low",
        label = "Low",
        detail = "कम GPU/RAM वाले डिवाइस के लिए (30fps, हल्की रेंडरिंग)"
    ),
    MEDIUM(
        prefValue = "medium",
        label = "Medium",
        detail = "संतुलित डिफ़ॉल्ट — अच्छी गुणवत्ता और स्मूद परफ़ॉर्मेंस"
    ),
    HIGH(
        prefValue = "high",
        label = "High",
        detail = "अच्छे GPU के लिए — तेज़ डिटेल और रिफ़्लेक्शन"
    );

    companion object {
        fun fromPref(value: String?): AvatarQuality =
            values().firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: MEDIUM
    }
}

data class ApiConfig(
    val provider: AiProvider,
    val apiKey: String,
    val model: String,
    val customBaseUrl: String
)

class SettingsRepository(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("pooja_settings", Context.MODE_PRIVATE)
    private val secureStore = SecureKeyStore(context)

    fun getProvider(): AiProvider =
        AiProvider.fromName(prefs.getString(KEY_PROVIDER, null))

    fun setProvider(provider: AiProvider) {
        prefs.edit().putString(KEY_PROVIDER, provider.name).apply()
    }

    fun getApiKey(provider: AiProvider): String =
        secureStore.getSecret(secretName(provider))

    fun saveApiKey(provider: AiProvider, apiKey: String) {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) {
            secureStore.removeSecret(secretName(provider))
        } else {
            secureStore.saveSecret(secretName(provider), trimmed)
        }
    }

    fun removeApiKey(provider: AiProvider) {
        secureStore.removeSecret(secretName(provider))
    }

    fun getModel(provider: AiProvider): String {
        val prefKey = "model_${provider.name.lowercase()}"
        val stored = prefs.getString(prefKey, null)
        if (stored.isNullOrBlank()) return provider.defaultModel
        // Migrate legacy/retired model IDs to the new official default.
        // Other IDs are preserved so dynamically fetched Gemini models persist across restarts.
        if (stored in LEGACY_MODEL_IDS) {
            prefs.edit().putString(prefKey, provider.defaultModel).apply()
            return provider.defaultModel
        }
        return stored
    }

    fun setModel(provider: AiProvider, model: String) {
        prefs.edit().putString("model_${provider.name.lowercase()}", model.trim()).apply()
    }

    fun getCustomBaseUrl(): String =
        prefs.getString(KEY_CUSTOM_BASE_URL, null)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_CUSTOM_BASE_URL

    fun setCustomBaseUrl(url: String) {
        prefs.edit().putString(KEY_CUSTOM_BASE_URL, url.trim()).apply()
    }

    fun currentConfig(): ApiConfig {
        val provider = getProvider()
        return ApiConfig(
            provider = provider,
            apiKey = getApiKey(provider),
            model = getModel(provider),
            customBaseUrl = getCustomBaseUrl()
        )
    }

    fun getPersonality(): Personality =
        Personality.fromName(prefs.getString(KEY_PERSONALITY, null))

    fun setPersonality(personality: Personality) {
        prefs.edit().putString(KEY_PERSONALITY, personality.name).apply()
    }

    fun getPersonaMode(): PersonaMode =
        PersonaMode.fromName(prefs.getString(KEY_PERSONA_MODE, null))

    fun setPersonaMode(mode: PersonaMode) {
        prefs.edit().putString(KEY_PERSONA_MODE, mode.name).apply()
    }

    /** Explicit TTS voice name from the installed engine; blank = automatic Indian female Hindi. */
    fun getVoiceName(): String = prefs.getString(KEY_VOICE_NAME, null)?.trim().orEmpty()

    fun setVoiceName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) prefs.edit().remove(KEY_VOICE_NAME).apply()
        else prefs.edit().putString(KEY_VOICE_NAME, trimmed).apply()
    }

    fun getThemeMode(): String {
        val stored = prefs.getString(KEY_THEME_MODE, null)
        // Only Light and Dark are supported. Migrate any legacy/system value to Dark.
        return if (stored == THEME_LIGHT) THEME_LIGHT else THEME_DARK
    }

    fun setThemeMode(mode: String) {
        val normalized = if (mode == THEME_LIGHT) THEME_LIGHT else THEME_DARK
        prefs.edit().putString(KEY_THEME_MODE, normalized).apply()
    }

    fun getVoiceGender(): String = prefs.getString(KEY_VOICE_GENDER, null) ?: VOICE_FEMALE

    fun setVoiceGender(gender: String) {
        prefs.edit().putString(KEY_VOICE_GENDER, gender).apply()
    }

    fun getSpeechRate(): Float = prefs.getFloat(KEY_SPEECH_RATE, 1.0f)

    fun setSpeechRate(rate: Float) {
        prefs.edit().putFloat(KEY_SPEECH_RATE, rate.coerceIn(0.5f, 2.0f)).apply()
    }

    fun isVoiceOutputEnabled(): Boolean = prefs.getBoolean(KEY_VOICE_OUTPUT, true)

    fun setVoiceOutputEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOICE_OUTPUT, enabled).apply()
    }

    fun getVoicePitch(): Float = prefs.getFloat(KEY_VOICE_PITCH, 1.0f)

    fun setVoicePitch(pitch: Float) {
        prefs.edit().putFloat(KEY_VOICE_PITCH, pitch.coerceIn(0.6f, 1.6f)).apply()
    }

    fun isWakeWordEnabled(): Boolean = prefs.getBoolean(KEY_WAKE_WORD, true)

    fun setWakeWordEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKE_WORD, enabled).apply()
    }

    fun isAlwaysReadyMode(): Boolean = prefs.getBoolean(KEY_ALWAYS_READY, true)

    fun setAlwaysReadyMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALWAYS_READY, enabled).apply()
    }

    fun isContinuousConversation(): Boolean = prefs.getBoolean(KEY_CONTINUOUS, true)

    fun setContinuousConversation(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CONTINUOUS, enabled).apply()
    }

    fun isBargeInEnabled(): Boolean = prefs.getBoolean(KEY_BARGE_IN, true)

    fun setBargeInEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BARGE_IN, enabled).apply()
    }

    fun isOfflineSpeechPreferred(): Boolean = prefs.getBoolean(KEY_OFFLINE_SPEECH, true)

    fun setOfflineSpeechPreferred(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OFFLINE_SPEECH, enabled).apply()
    }

    /** Direct Call Mode: ON executes unambiguous contact calls without extra confirmation. */
    fun isDirectCallEnabled(): Boolean = prefs.getBoolean(KEY_DIRECT_CALL, false)

    fun setDirectCallEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DIRECT_CALL, enabled).apply()
    }

    /** Auto mode prefers the installed DREAM Personal local model when available. */
    fun isPreferLocalAi(): Boolean = prefs.getBoolean(KEY_PREFER_LOCAL_AI, true)

    fun setPreferLocalAi(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_LOCAL_AI, enabled).apply()
    }

    /**
     * Privacy lock: when ON, all AI requests stay on-device (local model only).
     * No cloud provider is contacted even when the device is online.
     */
    fun isLocalAiOnly(): Boolean = prefs.getBoolean(KEY_LOCAL_AI_ONLY, false)

    fun setLocalAiOnly(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOCAL_AI_ONLY, enabled).apply()
    }

    /** Local inference sampling temperature (0 = deterministic, up to 1.5). */
    fun getLocalAiTemperature(): Float =
        prefs.getFloat(KEY_LOCAL_AI_TEMPERATURE, 0.7f).coerceIn(0f, 1.5f)

    fun setLocalAiTemperature(value: Float) {
        prefs.edit().putFloat(KEY_LOCAL_AI_TEMPERATURE, value.coerceIn(0f, 1.5f)).apply()
    }

    /** Local llama.cpp context window in tokens: 1024, 2048 (default) or 4096. */
    fun getLocalAiContextSize(): Int {
        val size = prefs.getInt(KEY_LOCAL_AI_CONTEXT_SIZE, 2048)
        return if (size in LOCAL_AI_CONTEXT_SIZES) size else 2048
    }

    fun setLocalAiContextSize(size: Int) {
        val normalized = if (size in LOCAL_AI_CONTEXT_SIZES) size else 2048
        prefs.edit().putInt(KEY_LOCAL_AI_CONTEXT_SIZE, normalized).apply()
    }

    fun isWebSearchEnabled(): Boolean = prefs.getBoolean(KEY_WEB_SEARCH, true)

    fun setWebSearchEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WEB_SEARCH, enabled).apply()
    }

    fun getActiveConversationId(): Long? =
        prefs.getLong(KEY_ACTIVE_CONVERSATION, 0L).takeIf { it > 0L }

    fun setActiveConversationId(id: Long) {
        prefs.edit().putLong(KEY_ACTIVE_CONVERSATION, id).apply()
    }

    fun clearActiveConversationId() {
        prefs.edit().remove(KEY_ACTIVE_CONVERSATION).apply()
    }

    // ---------------- Legacy 3D Avatar (rollback / experimental only) ----------------
    // The active avatar is the built-in animated 2D female renderer. This legacy
    // WebGL/GLB toggle defaults OFF so existing installs move to 2D immediately.

    fun isAvatar3DEnabled(): Boolean = prefs.getBoolean(KEY_AVATAR_LEGACY_3D_ENABLED, false)

    fun setAvatar3DEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AVATAR_LEGACY_3D_ENABLED, enabled).apply()
    }

    fun getAvatarQuality(): AvatarQuality =
        AvatarQuality.fromPref(prefs.getString(KEY_AVATAR_QUALITY, null))

    fun setAvatarQuality(quality: AvatarQuality) {
        prefs.edit().putString(KEY_AVATAR_QUALITY, quality.prefValue).apply()
    }

    /** Natural animation intensity multiplier, clamped to 0.4x..1.6x (default 1.0x). */
    fun getAvatarAnimationIntensity(): Float =
        prefs.getFloat(KEY_AVATAR_ANIMATION_INTENSITY, 1.0f)
            .coerceIn(MIN_AVATAR_INTENSITY, MAX_AVATAR_INTENSITY)

    fun setAvatarAnimationIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(MIN_AVATAR_INTENSITY, MAX_AVATAR_INTENSITY)
        prefs.edit().putFloat(KEY_AVATAR_ANIMATION_INTENSITY, clamped).apply()
    }

    fun isAvatarVoiceSyncEnabled(): Boolean = prefs.getBoolean(KEY_AVATAR_VOICE_SYNC, true)

    fun setAvatarVoiceSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AVATAR_VOICE_SYNC, enabled).apply()
    }

    fun isAvatarBackgroundFxEnabled(): Boolean = prefs.getBoolean(KEY_AVATAR_BG_FX, true)

    fun setAvatarBackgroundFxEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AVATAR_BG_FX, enabled).apply()
    }

    private fun secretName(provider: AiProvider): String =
        "api_key_${provider.name.lowercase()}"

    companion object {
        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"
        const val VOICE_FEMALE = "female"
        const val VOICE_MALE = "male"
        const val DEFAULT_CUSTOM_BASE_URL = "https://api.openai.com/v1"
        const val MIN_AVATAR_INTENSITY = 0.4f
        const val MAX_AVATAR_INTENSITY = 1.6f
        val LOCAL_AI_CONTEXT_SIZES = listOf(1024, 2048, 4096)

        private val LEGACY_MODEL_IDS = setOf(
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            "gemini-2.0-flash",
            "gemini-1.5-flash",
            "deepseek-chat",
            "deepseek-reasoner"
        )

        private const val KEY_PROVIDER = "provider"
        private const val KEY_CUSTOM_BASE_URL = "custom_base_url"
        private const val KEY_PERSONALITY = "personality"
        private const val KEY_PERSONA_MODE = "persona_mode"
        private const val KEY_VOICE_NAME = "voice_name"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_VOICE_GENDER = "voice_gender"
        private const val KEY_SPEECH_RATE = "speech_rate"
        private const val KEY_VOICE_OUTPUT = "voice_output_enabled"
        private const val KEY_VOICE_PITCH = "voice_pitch"
        private const val KEY_WAKE_WORD = "wake_word_enabled"
        private const val KEY_ALWAYS_READY = "always_ready_mode"
        private const val KEY_CONTINUOUS = "continuous_conversation"
        private const val KEY_BARGE_IN = "barge_in_enabled"
        private const val KEY_OFFLINE_SPEECH = "offline_speech_preferred"
        private const val KEY_DIRECT_CALL = "direct_call_mode"
        private const val KEY_PREFER_LOCAL_AI = "prefer_local_ai"
        private const val KEY_LOCAL_AI_ONLY = "local_ai_only"
        private const val KEY_WEB_SEARCH = "web_search_enabled"
        private const val KEY_LOCAL_AI_TEMPERATURE = "local_ai_temperature"
        private const val KEY_LOCAL_AI_CONTEXT_SIZE = "local_ai_context_size"
        private const val KEY_ACTIVE_CONVERSATION = "active_conversation_id"
        private const val KEY_AVATAR_3D_ENABLED = "avatar_3d_enabled"
        private const val KEY_AVATAR_LEGACY_3D_ENABLED = "avatar_legacy_3d_experimental"
        private const val KEY_AVATAR_QUALITY = "avatar_quality"
        private const val KEY_AVATAR_ANIMATION_INTENSITY = "avatar_animation_intensity"
        private const val KEY_AVATAR_VOICE_SYNC = "avatar_voice_sync"
        private const val KEY_AVATAR_BG_FX = "avatar_background_fx"
    }
}
