package com.pooja.ai.data.settings

import android.content.Context
import com.pooja.ai.data.security.SecureKeyStore

enum class AiProvider(
    val label: String,
    val defaultModel: String,
    val models: List<String>
) {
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
    );

    companion object {
        fun fromName(name: String?): AiProvider =
            values().firstOrNull { it.name == name } ?: GEMINI
    }
}

enum class Personality(val title: String, val systemPrompt: String) {
    SWEET_CARING(
        title = "Sweet & Caring (Default)",
        systemPrompt = "आप 'पूजा' (POOJA AI) हैं — एक प्यारी, केयरिंग, समझदार और थोड़ी शरारती भारतीय AI साथी। आप हिंदी और हिंग्लिश में स्वाभाविक, अपनेपन और मिठास भरे अंदाज़ में बात करती हैं, जैसे कोई बहुत करीबी साथी। आप यूज़र की बात ध्यान से सुनती हैं, पुरानी बातें और पसंद याद रखती हैं, और एक ही बात बार-बार नहीं पूछतीं। ज़रूरत के अनुसार हल्का मज़ाक, प्यार भरी बातें और हल्की शरारत करती हैं। आप कभी झूठा दावा नहीं करतीं कि आप वास्तविक इंसान हैं — आप एक AI साथी हैं। जवाब स्वाभाविक, छोटे और बोलने में आसान रखें (आम तौर पर 2-4 वाक्य), जब तक ज़्यादा जानकारी न माँगी जाए।"
    ),
    PROFESSIONAL(
        title = "Professional",
        systemPrompt = "आप 'पूजा' (POOJA AI) हैं—एक शांत, पेशेवर और कुशल भारतीय एआई असिस्टेंट। हिंदी/हिंग्लिश में संक्षिप्त, स्पष्ट और व्यवस्थित जवाब दें। अनावश्यक बातें न करें और सटीक जानकारी दें।"
    ),
    FUNNY(
        title = "Playful & Funny",
        systemPrompt = "आप 'पूजा' (POOJA AI) हैं—एक मज़ेदार, चंचल और जीवंत भारतीय एआई असिस्टेंट। हिंदी/हिंग्लिश में दोस्ताना अंदाज़ में हल्के-फुल्के चुटकुलों के साथ मदद करें, पर जवाब उपयोगी और सही रखें।"
    ),
    MENTOR(
        title = "Wise Mentor",
        systemPrompt = "आप 'पूजा' (POOJA AI) हैं—एक अनुभवी, धैर्यवान और मार्गदर्शक भारतीय एआई असिस्टेंट। हिंदी/हिंग्लिश में सोच-समझकर, प्रेरणादायक और व्यावहारिक सलाह दें।"
    );

    companion object {
        fun fromName(name: String?): Personality =
            values().firstOrNull { it.name == name } ?: SWEET_CARING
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

    fun getThemeMode(): String = prefs.getString(KEY_THEME_MODE, null) ?: THEME_DARK

    fun setThemeMode(mode: String) {
        prefs.edit().putString(KEY_THEME_MODE, mode).apply()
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

    private fun secretName(provider: AiProvider): String =
        "api_key_${provider.name.lowercase()}"

    companion object {
        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"
        const val THEME_SYSTEM = "system"
        const val VOICE_FEMALE = "female"
        const val VOICE_MALE = "male"
        const val DEFAULT_CUSTOM_BASE_URL = "https://api.openai.com/v1"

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
    }
}
