package com.pooja.ai.data.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

class PoojaVoiceManager(context: Context, private val onInitStatus: (Boolean) -> Unit) {

    private var tts: TextToSpeech? = null
    private var gender: String = "female"
    private var speechRate: Float = 1.0f

    var isInitialized = false
        private set

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val hindiLocale = Locale("hi", "IN")
                val result = tts?.setLanguage(hindiLocale)
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.language = Locale("en", "IN")
                }
                applyPreferredVoice()
                tts?.setSpeechRate(speechRate)
                isInitialized = true
                onInitStatus(true)
            } else {
                isInitialized = false
                onInitStatus(false)
            }
        }
    }

    /** gender: "female" (default Indian Female Hindi) or "male" */
    fun configure(gender: String, speechRate: Float) {
        this.gender = gender
        this.speechRate = speechRate.coerceIn(0.5f, 2.0f)
        if (isInitialized) {
            applyPreferredVoice()
            tts?.setSpeechRate(this.speechRate)
        }
    }

    private fun applyPreferredVoice() {
        try {
            val voices: Set<Voice>? = tts?.voices
            if (voices == null || voices.isEmpty()) return
            val hindiVoices = voices.filter { it.locale.language.equals("hi", ignoreCase = true) }
            val candidates = if (hindiVoices.isNotEmpty()) hindiVoices else voices.toList()

            val preferred = if (gender.equals("male", ignoreCase = true)) {
                candidates.firstOrNull {
                    it.name.contains("male", ignoreCase = true) &&
                        !it.name.contains("female", ignoreCase = true)
                } ?: candidates.firstOrNull { it.locale.language.equals("hi", ignoreCase = true) }
            } else {
                candidates.firstOrNull {
                    it.name.contains("female", ignoreCase = true)
                } ?: candidates.firstOrNull { it.locale.language.equals("hi", ignoreCase = true) }
            }

            if (preferred != null) {
                tts?.voice = preferred
            }
        } catch (e: Exception) {
            // Fallback to default voice if voice selection fails
        }
    }

    fun speak(text: String) {
        if (isInitialized && text.isNotBlank()) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pooja_tts_id")
        }
    }

    fun stop() {
        tts?.stop()
    }

    fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.5f, 2.0f)
        tts?.setSpeechRate(speechRate)
    }

    fun setPitch(pitch: Float) {
        tts?.setPitch(pitch)
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}
