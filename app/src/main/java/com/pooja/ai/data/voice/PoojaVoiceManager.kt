package com.pooja.ai.data.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/**
 * Receives real Android TextToSpeech playback events. All callbacks are delivered
 * on the main thread and only for the currently active utterance of this manager.
 */
interface VoicePlaybackListener {
    fun onSpeechStart(utteranceId: String, text: String)
    fun onSpeechRange(utteranceId: String, start: Int, end: Int)
    fun onSpeechDone(utteranceId: String)
    fun onSpeechError(utteranceId: String)
    fun onSpeechStop(utteranceId: String?)
}

class PoojaVoiceManager(context: Context, private val onInitStatus: (Boolean) -> Unit) {

    private var tts: TextToSpeech? = null
    private var gender: String = "female"
    private var speechRate: Float = 1.0f
    private var pitch: Float = 1.0f
    private var currentUtteranceId: String? = null
    private var spokenText: String = ""
    private var onDoneCallback: (() -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Optional observer for real TTS playback events (used by the assistant service
     * to drive the 3D avatar lip-sync). Set/cleared on the main thread.
     */
    var playbackListener: VoicePlaybackListener? = null

    /** Speech rate currently applied to TextToSpeech (0.5x..2.0x). */
    val currentSpeechRate: Float
        get() = speechRate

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
                tts?.setPitch(pitch)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        mainHandler.post {
                            if (utteranceId != null && utteranceId == currentUtteranceId) {
                                playbackListener?.onSpeechStart(utteranceId, spokenText)
                            }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        mainHandler.post {
                            if (utteranceId != null && utteranceId == currentUtteranceId) {
                                val callback = onDoneCallback
                                onDoneCallback = null
                                currentUtteranceId = null
                                playbackListener?.onSpeechDone(utteranceId)
                                callback?.invoke()
                            }
                        }
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        mainHandler.post {
                            if (utteranceId != null && utteranceId == currentUtteranceId) {
                                val callback = onDoneCallback
                                onDoneCallback = null
                                currentUtteranceId = null
                                playbackListener?.onSpeechStop(utteranceId)
                                callback?.invoke()
                            }
                        }
                    }

                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        mainHandler.post {
                            if (utteranceId != null && utteranceId == currentUtteranceId) {
                                playbackListener?.onSpeechRange(utteranceId, start, end)
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        handleSpeechError(utteranceId)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        handleSpeechError(utteranceId)
                    }
                })
                isInitialized = true
                onInitStatus(true)
            } else {
                isInitialized = false
                onInitStatus(false)
            }
        }
    }

    private fun handleSpeechError(utteranceId: String?) {
        mainHandler.post {
            if (utteranceId != null && utteranceId == currentUtteranceId) {
                val callback = onDoneCallback
                onDoneCallback = null
                currentUtteranceId = null
                playbackListener?.onSpeechError(utteranceId)
                callback?.invoke()
            }
        }
    }

    /** gender: "female" (default Indian Female Hindi) or "male" */
    fun configure(gender: String, speechRate: Float, pitch: Float = this.pitch) {
        this.gender = gender
        this.speechRate = speechRate.coerceIn(0.5f, 2.0f)
        this.pitch = pitch.coerceIn(0.6f, 1.6f)
        if (isInitialized) {
            applyPreferredVoice()
            tts?.setSpeechRate(this.speechRate)
            tts?.setPitch(this.pitch)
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

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        if (isInitialized && text.isNotBlank()) {
            // Any previous utterance is flushed by QUEUE_FLUSH: inform observers first
            // so the UI never keeps animating to stale speech.
            val previous = currentUtteranceId
            if (previous != null) {
                onDoneCallback = null
                playbackListener?.onSpeechStop(previous)
            }
            val id = "pooja_tts_${System.nanoTime()}"
            currentUtteranceId = id
            spokenText = text
            onDoneCallback = onDone
            val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
            if (result != TextToSpeech.SUCCESS) {
                val callback = onDoneCallback
                onDoneCallback = null
                currentUtteranceId = null
                playbackListener?.onSpeechError(id)
                callback?.invoke()
            }
        } else {
            onDone?.invoke()
        }
    }

    fun stop() {
        val previous = currentUtteranceId
        currentUtteranceId = null
        onDoneCallback = null
        try {
            tts?.stop()
        } catch (e: Exception) {
            // TTS engine may already be gone.
        }
        if (previous != null) playbackListener?.onSpeechStop(previous)
    }

    fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.5f, 2.0f)
        tts?.setSpeechRate(speechRate)
    }

    fun setPitch(pitch: Float) {
        this.pitch = pitch.coerceIn(0.6f, 1.6f)
        tts?.setPitch(this.pitch)
    }

    fun shutdown() {
        val previous = currentUtteranceId
        currentUtteranceId = null
        onDoneCallback = null
        if (previous != null) playbackListener?.onSpeechStop(previous)
        playbackListener = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
            // Ignore shutdown errors from a dead engine.
        }
    }
}
