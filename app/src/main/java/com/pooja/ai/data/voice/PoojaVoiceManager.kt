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

    /** A real TextToSpeech voice exposed by the device engine for selection. */
    data class VoiceOption(val name: String, val label: String)

    private var tts: TextToSpeech? = null
    private var gender: String = "female"
    private var speechRate: Float = 1.0f
    private var pitch: Float = 1.0f
    private var preferredVoiceName: String = ""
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
    fun configure(gender: String, speechRate: Float, pitch: Float = this.pitch, voiceName: String? = null) {
        this.gender = gender
        this.speechRate = speechRate.coerceIn(0.5f, 2.0f)
        this.pitch = pitch.coerceIn(0.6f, 1.6f)
        if (voiceName != null) this.preferredVoiceName = voiceName.trim()
        if (isInitialized) {
            applyPreferredVoice()
            tts?.setSpeechRate(this.speechRate)
            tts?.setPitch(this.pitch)
        }
    }

    /** Voices actually installed in the active device TTS engine (Hindi / Indian English). */
    fun availableVoices(): List<VoiceOption> {
        if (!isInitialized) return emptyList()
        return try {
            val voices = tts?.voices?.toList().orEmpty()
            voices
                .filter { voice ->
                    val loc = voice.locale
                    loc.language.equals("hi", ignoreCase = true) ||
                        (loc.language.equals("en", ignoreCase = true) &&
                            loc.country.equals("IN", ignoreCase = true)) ||
                        loc.country.equals("IN", ignoreCase = true)
                }
                .sortedWith(
                    compareBy<Voice>(
                        { if (it.locale.language.equals("hi", ignoreCase = true)) 0 else 1 },
                        { if (it.isNetworkConnectionRequired) 1 else 0 },
                        { it.name }
                    )
                )
                .map { voice ->
                    val loc = voice.locale
                    val mode = if (voice.isNetworkConnectionRequired) "Network" else "Offline"
                    VoiceOption(
                        name = voice.name,
                        label = "${loc.displayName} • ${voice.name} ($mode)"
                    )
                }
                .distinctBy { it.name }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** The voice currently selected by the engine (or the requested explicit name). */
    fun currentVoiceName(): String = try {
        tts?.voice?.name ?: preferredVoiceName
    } catch (e: Exception) {
        preferredVoiceName
    }

    private fun applyPreferredVoice() {
        try {
            val voices: List<Voice> = tts?.voices?.toList().orEmpty()
            if (voices.isEmpty()) return

            val explicit = preferredVoiceName.trim()
            if (explicit.isNotEmpty()) {
                val match = voices.firstOrNull { it.name == explicit }
                if (match != null) {
                    tts?.voice = match
                    return
                }
            }

            val isMale = gender.equals("male", ignoreCase = true)
            val hindiVoices = voices.filter { it.locale.language.equals("hi", ignoreCase = true) }
            val indianVoices = voices.filter { it.locale.country.equals("IN", ignoreCase = true) }
            val base = when {
                hindiVoices.isNotEmpty() -> hindiVoices
                indianVoices.isNotEmpty() -> indianVoices
                else -> voices
            }

            // Prefer a matching-gender voice when the engine encodes it in the
            // name, then offline-capable Hindi/Indian voices. Never assumes a
            // voice exists if the engine does not provide one.
            val matching = base.filter { voice ->
                val n = voice.name.lowercase(Locale.US)
                val nameFemale = n.contains("female")
                val nameMale = n.contains("male") && !nameFemale
                if (isMale) !nameFemale else !nameMale
            }.ifEmpty { base }

            val preferred = matching.sortedWith(
                compareBy<Voice>(
                    { voice ->
                        val n = voice.name.lowercase(Locale.US)
                        val hasPreferredGender = if (isMale) {
                            n.contains("male") && !n.contains("female")
                        } else {
                            n.contains("female")
                        }
                        if (hasPreferredGender) 0 else 1
                    },
                    { if (it.isNetworkConnectionRequired) 1 else 0 },
                    { if (it.locale.language.equals("hi", ignoreCase = true)) 0 else 1 },
                    { it.name }
                )
            ).firstOrNull()

            if (preferred != null) {
                tts?.voice = preferred
                // Keep engine language aligned with the chosen voice locale.
                tts?.language = preferred.locale
            }
        } catch (e: Exception) {
            // Fallback to default voice if voice selection fails
        }
    }

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        if (text.isBlank()) {
            onDone?.invoke()
            return
        }
        if (!isInitialized) {
            // Never pretend speech played: surface a real TTS failure and let the
            // assistant show an honest error instead of silently continuing.
            val errorId = "pooja_tts_unavailable_${System.nanoTime()}"
            currentUtteranceId = null
            spokenText = ""
            playbackListener?.onSpeechError(errorId)
            onDone?.invoke()
            return
        }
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
        val result = try {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (e: Exception) {
            TextToSpeech.ERROR
        }
        if (result != TextToSpeech.SUCCESS) {
            val callback = onDoneCallback
            onDoneCallback = null
            currentUtteranceId = null
            playbackListener?.onSpeechError(id)
            callback?.invoke()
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
