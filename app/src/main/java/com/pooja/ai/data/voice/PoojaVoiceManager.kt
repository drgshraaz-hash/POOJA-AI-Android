package com.pooja.ai.data.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

class PoojaVoiceManager(context: Context, private val onInitStatus: (Boolean) -> Unit) {
    private var tts: TextToSpeech? = null
    var isInitialized = false
        private set

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                // Set Hindi as default locale
                val hindiLocale = Locale("hi", "IN")
                val result = tts?.setLanguage(hindiLocale)
                
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    // Fallback to English (India) or default English if Hindi voice data is missing
                    tts?.language = Locale("en", "IN")
                }

                // Try to select an Indian female voice if available
                setIndianFemaleVoice()

                isInitialized = true
                onInitStatus(true)
            } else {
                isInitialized = false
                onInitStatus(false)
            }
        }
    }

    private fun setIndianFemaleVoice() {
        try {
            val voices: Set<Voice>? = tts?.voices
            if (voices != null) {
                val hindiFemaleVoice = voices.firstOrNull { 
                    it.locale.language.contains("hi", ignoreCase = true) && 
                    it.name.contains("female", ignoreCase = true) 
                } ?: voices.firstOrNull { 
                    it.locale.language.contains("hi", ignoreCase = true) 
                } ?: voices.firstOrNull { 
                    it.name.contains("female", ignoreCase = true) 
                }

                if (hindiFemaleVoice != null) {
                    tts?.voice = hindiFemaleVoice
                }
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
        tts?.setSpeechRate(rate) // Normal is 1.0f
    }

    fun setPitch(pitch: Float) {
        tts?.setPitch(pitch) // Normal is 1.0f for female voice softness
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}
