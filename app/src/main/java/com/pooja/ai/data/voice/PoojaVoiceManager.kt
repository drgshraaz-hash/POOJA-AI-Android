package com.pooja.ai.data.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Receives real audio playback events. All callbacks are delivered on the main
 * thread and only for the currently active utterance of this manager.
 */
interface VoicePlaybackListener {
    fun onSpeechStart(utteranceId: String, text: String)
    fun onSpeechRange(utteranceId: String, start: Int, end: Int)
    fun onSpeechDone(utteranceId: String)
    fun onSpeechError(utteranceId: String)
    fun onSpeechStop(utteranceId: String?)

    /** Audio source actually playing: "pcm-amplitude" or "tts-text-fallback". */
    fun onSpeechMode(utteranceId: String, mode: String) {}

    /** Measured RMS amplitude (0..1) from the decoded synthesized PCM audio. */
    fun onSpeechAmplitude(utteranceId: String, amplitude: Float) {}
}

/**
 * Hindi/Hinglish TTS with real synthesized-audio amplitude lip-sync.
 *
 * Path: TextToSpeech.synthesizeToFile() -> decode WAV/PCM -> compute RMS
 * envelope from the actual samples -> play through AudioTrack -> emit
 * amplitude updates aligned with AudioTrack.getPlaybackHeadPosition().
 *
 * If an engine cannot synthesize to a WAV file (or playback cannot start),
 * the manager falls back to the normal TextToSpeech.speak() engine and reports
 * "tts-text-fallback", so the avatar uses its text schedule while still only
 * animating during real TTS playback events. Failures are never hidden as
 * successful speech.
 */
class PoojaVoiceManager(context: Context, private val onInitStatus: (Boolean) -> Unit) {

    companion object {
        const val AUDIO_MODE_PCM = "pcm-amplitude"
        const val AUDIO_MODE_TEXT = "tts-text-fallback"
        private const val SYNTH_TIMEOUT_MS = 9000L
        private const val AMPLITUDE_WINDOW_MS = 40
        private const val TAG = "PoojaTts"
    }

    /** A real TextToSpeech voice exposed by the device engine for selection. */
    data class VoiceOption(val name: String, val label: String)

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var gender: String = "female"
    private var speechRate: Float = 1.0f
    private var pitch: Float = 1.0f
    private var preferredVoiceName: String = ""
    @Volatile
    private var currentUtteranceId: String? = null
    @Volatile
    private var currentKind: Int = KIND_NONE
    private var currentStarted: Boolean = false
    private var spokenText: String = ""
    private var onDoneCallback: (() -> Unit)? = null
    private var synthFile: File? = null
    private var synthTimeout: Runnable? = null
    @Volatile
    private var activeTrack: AudioTrack? = null
    private val playbackToken = AtomicInteger(0)
    private val trackLock = Any()
    private val playbackExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager by lazy { appContext.getSystemService(AudioManager::class.java) }
    private var focusRequest: AudioFocusRequest? = null
    private var focusHeld = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        mainHandler.post {
            if (change == AudioManager.AUDIOFOCUS_LOSS ||
                change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                Log.d(TAG, "audio focus lost ($change) — stopping active speech safely")
                handleAudioFocusLoss()
            }
        }
    }

    /**
     * Optional observer for real audio playback events (used by the assistant
     * service to drive the 3D avatar lip-sync). Set/cleared on the main thread.
     */
    var playbackListener: VoicePlaybackListener? = null

    /** Speech rate currently applied to TextToSpeech (0.5x..2.0x). */
    val currentSpeechRate: Float
        get() = speechRate

    var isInitialized = false
        private set

    init {
        tts = TextToSpeech(appContext) { status ->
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
                        mainHandler.post { handleTtsStart(utteranceId) }
                    }

                    override fun onDone(utteranceId: String?) {
                        mainHandler.post { handleTtsDone(utteranceId) }
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        mainHandler.post { handleTtsStop(utteranceId) }
                    }

                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        mainHandler.post { handleTtsRange(utteranceId, start, end) }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post { handleTtsError(utteranceId) }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.post { handleTtsError(utteranceId) }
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

    private fun synthId(utteranceId: String): String = "${utteranceId}_synth"

    private fun isCurrent(id: String?): Boolean =
        id != null && id == currentUtteranceId

    private fun isPlaybackCurrent(id: String, token: Int): Boolean =
        token == playbackToken.get() && currentUtteranceId == id && currentKind == KIND_PCM

    private fun handleTtsStart(utteranceId: String?) {
        if (utteranceId == null) return
        if (isCurrent(utteranceId) && currentKind == KIND_TTS) {
            currentStarted = true
            playbackListener?.onSpeechStart(utteranceId, spokenText)
        }
    }

    private fun handleTtsDone(utteranceId: String?) {
        if (utteranceId == null) return
        val current = currentUtteranceId ?: return
        if (utteranceId == synthId(current)) {
            if (currentKind == KIND_SYNTH) {
                cancelSynthTimeout()
                startPcmPlayback(current)
            }
            return
        }
        if (utteranceId == current && currentKind == KIND_TTS) {
            finishCurrent(notifyDone = true)
        }
    }

    private fun handleTtsStop(utteranceId: String?) {
        if (utteranceId == null) return
        val current = currentUtteranceId ?: return
        if (utteranceId == synthId(current)) {
            // The engine aborted synthesis without a usable file: speak normally.
            if (currentKind == KIND_SYNTH) {
                cancelSynthTimeout()
                fallbackToTextTts(current)
            }
            return
        }
        if (utteranceId == current && currentKind == KIND_TTS) {
            finishCurrent(notifyDone = false)
        }
    }

    private fun handleTtsRange(utteranceId: String?, start: Int, end: Int) {
        if (utteranceId == null) return
        if (isCurrent(utteranceId) && currentKind == KIND_TTS && currentStarted) {
            playbackListener?.onSpeechRange(utteranceId, start, end)
        }
    }

    private fun handleTtsError(utteranceId: String?) {
        if (utteranceId == null) return
        val current = currentUtteranceId ?: return
        if (utteranceId == synthId(current)) {
            if (currentKind == KIND_SYNTH) {
                cancelSynthTimeout()
                fallbackToTextTts(current)
            }
            return
        }
        if (utteranceId == current && currentKind == KIND_TTS) {
            finishCurrent(error = true)
        }
    }

    private fun requestAudioFocus() {
        if (focusHeld) return
        val mgr = audioManager ?: return
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(focusListener, mainHandler)
                .build()
            focusRequest = request
            val result = mgr.requestAudioFocus(request)
            focusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ||
                result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED
            Log.d(TAG, "audio focus request result=$result")
        } catch (e: Exception) {
            Log.w(TAG, "audio focus request failed: ${e.localizedMessage}")
        }
    }

    private fun abandonAudioFocus() {
        if (!focusHeld && focusRequest == null) return
        try {
            focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        } catch (e: Exception) {
            // ignore
        }
        focusHeld = false
        focusRequest = null
    }

    private fun handleAudioFocusLoss() {
        val id = currentUtteranceId ?: return
        val callback = onDoneCallback
        cancelSynthTimeout()
        stopActiveTrack()
        currentUtteranceId = null
        currentKind = KIND_NONE
        currentStarted = false
        onDoneCallback = null
        deleteSynthFile()
        try { tts?.stop() } catch (e: Exception) {}
        abandonAudioFocus()
        playbackListener?.onSpeechStop(id)
        callback?.invoke()
    }

    private fun cancelSynthTimeout() {
        synthTimeout?.let { mainHandler.removeCallbacks(it) }
        synthTimeout = null
    }

    private fun deleteSynthFile() {
        try { synthFile?.delete() } catch (e: Exception) {}
        synthFile = null
    }

    /** Stops active AudioTrack playback (owned/released by the playback thread). */
    private fun stopActiveTrack() {
        synchronized(trackLock) {
            playbackToken.incrementAndGet()
            val track = activeTrack
            if (track != null) {
                try { track.pause() } catch (e: Exception) {}
                try { track.flush() } catch (e: Exception) {}
            }
        }
    }

    private fun finishCurrent(notifyDone: Boolean = false, error: Boolean = false) {
        val id = currentUtteranceId ?: return
        val started = currentStarted
        val callback = onDoneCallback
        cancelSynthTimeout()
        currentUtteranceId = null
        currentKind = KIND_NONE
        currentStarted = false
        onDoneCallback = null
        deleteSynthFile()
        abandonAudioFocus()
        when {
            error -> playbackListener?.onSpeechError(id)
            notifyDone -> playbackListener?.onSpeechDone(id)
            started -> playbackListener?.onSpeechStop(id)
        }
        callback?.invoke()
    }

    private fun stopInternal() {
        val previous = currentUtteranceId
        cancelSynthTimeout()
        stopActiveTrack()
        currentUtteranceId = null
        currentKind = KIND_NONE
        currentStarted = false
        onDoneCallback = null
        deleteSynthFile()
        abandonAudioFocus()
        try { tts?.stop() } catch (e: Exception) {}
        if (previous != null) playbackListener?.onSpeechStop(previous)
    }

    private fun startPcmPlayback(id: String) {
        if (!isCurrent(id) || currentKind != KIND_SYNTH) return
        val file = synthFile ?: run {
            fallbackToTextTts(id)
            return
        }
        synthFile = null
        cancelSynthTimeout()
        currentKind = KIND_PCM
        val token = playbackToken.get()
        val text = spokenText
        try {
            playbackExecutor.execute {
                val decoded = try {
                    val bytes = file.readBytes()
                    WavPcm.parse(bytes)
                } catch (e: Exception) {
                    null
                } finally {
                    try { file.delete() } catch (e: Exception) {}
                }
                if (decoded == null || decoded.frameCount <= 0) {
                    mainHandler.post { handlePcmUnavailable(id, token, text) }
                    return@execute
                }
                val envelope = WavPcm.rmsEnvelope(decoded, AMPLITUDE_WINDOW_MS)
                val windowFrames = maxOf(1, decoded.sampleRate * AMPLITUDE_WINDOW_MS / 1000)
                playDecoded(id, token, text, decoded, envelope, windowFrames)
            }
        } catch (e: Exception) {
            handlePcmUnavailable(id, token, text)
        }
    }

    private fun handlePcmUnavailable(id: String, token: Int, text: String) {
        if (!isCurrent(id) || token != playbackToken.get() || currentKind != KIND_PCM) return
        if (currentStarted) {
            finishCurrent(error = true)
        } else {
            currentKind = KIND_SYNTH
            spokenText = text
            fallbackToTextTts(id)
        }
    }

    /** Honest fallback: normal Android TTS with text-schedule lip-sync gating. */
    private fun fallbackToTextTts(id: String) {
        if (!isCurrent(id)) return
        cancelSynthTimeout()
        deleteSynthFile()
        if (!isInitialized || tts == null) {
            finishCurrent(error = true)
            return
        }
        currentKind = KIND_TTS
        currentStarted = false
        playbackListener?.onSpeechMode(id, AUDIO_MODE_TEXT)
        val result = try {
            tts?.speak(spokenText, TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (e: Exception) {
            TextToSpeech.ERROR
        }
        if (result != TextToSpeech.SUCCESS) {
            finishCurrent(error = true)
        }
    }

    private fun playDecoded(
        id: String,
        token: Int,
        text: String,
        decoded: WavPcm.DecodedPcm,
        envelope: FloatArray,
        windowFrames: Int
    ) {
        if (!isPlaybackCurrent(id, token)) return
        val minBuffer = try {
            AudioTrack.getMinBufferSize(
                decoded.sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
        } catch (e: Exception) {
            AudioTrack.ERROR
        }
        if (minBuffer <= 0) {
            mainHandler.post { handlePcmUnavailable(id, token, text) }
            return
        }
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(decoded.sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuffer, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            null
        }
        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            try { track?.release() } catch (e: Exception) {}
            mainHandler.post { handlePcmUnavailable(id, token, text) }
            return
        }

        val playOk = synchronized(trackLock) {
            if (!isPlaybackCurrent(id, token)) {
                false
            } else {
                activeTrack = track
                try {
                    track.play()
                    true
                } catch (e: Exception) {
                    false
                }
            }
        }
        if (!playOk) {
            synchronized(trackLock) { if (activeTrack === track) activeTrack = null }
            try { track.release() } catch (e: Exception) {}
            mainHandler.post { handlePcmUnavailable(id, token, text) }
            return
        }

        // Real playback has started (AudioTrack.play succeeded): notify UI/avatar.
        mainHandler.post {
            if (token == playbackToken.get() && currentUtteranceId == id && currentKind == KIND_PCM) {
                currentStarted = true
                playbackListener?.onSpeechMode(id, AUDIO_MODE_PCM)
                playbackListener?.onSpeechStart(id, text)
            }
        }

        val pcm = decoded.pcm16
        var offset = 0
        var lastEnvIndex = -1
        var lastProgressChar = -1
        var lastProgressAt = 0L
        var completed = false
        var failed = false
        val startElapsed = SystemClock.elapsedRealtime()
        val maxDurationMs = decoded.durationMs + 5000L
        try {
            while (isPlaybackCurrent(id, token)) {
                if (offset < pcm.size) {
                    val toWrite = min(4096, pcm.size - offset)
                    val written = try {
                        track.write(pcm, offset, toWrite, AudioTrack.WRITE_NON_BLOCKING)
                    } catch (e: Exception) {
                        AudioTrack.ERROR
                    }
                    if (written > 0) {
                        offset += written
                    } else if (written < 0) {
                        failed = true
                        break
                    }
                }
                val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                if (head >= 0 && envelope.isNotEmpty()) {
                    val envIndex = min((head / windowFrames).toInt(), envelope.lastIndex)
                    if (envIndex != lastEnvIndex) {
                        lastEnvIndex = envIndex
                        val amplitude = envelope[envIndex]
                        mainHandler.post {
                            if (isPlaybackCurrent(id, token) && currentStarted) {
                                playbackListener?.onSpeechAmplitude(id, amplitude)
                            }
                        }
                    }
                }
                // Keep the text-viseme schedule aligned to actual synthesized
                // audio progress (character offset derived from playback head).
                val nowMs = SystemClock.elapsedRealtime()
                if (text.isNotEmpty() && decoded.frameCount > 0 &&
                    nowMs - lastProgressAt >= 100L) {
                    val ratio = (head.toDouble() / decoded.frameCount.toDouble()).coerceIn(0.0, 1.0)
                    val charPos = min(text.length, (ratio * text.length).toInt())
                    if (charPos != lastProgressChar) {
                        lastProgressChar = charPos
                        lastProgressAt = nowMs
                        val rangeEnd = min(text.length, charPos + 1)
                        mainHandler.post {
                            if (isPlaybackCurrent(id, token) && currentStarted) {
                                playbackListener?.onSpeechRange(id, charPos, rangeEnd)
                            }
                        }
                    }
                }
                if (offset >= pcm.size && head >= decoded.frameCount.toLong()) {
                    completed = true
                    break
                }
                if (SystemClock.elapsedRealtime() - startElapsed > maxDurationMs) {
                    failed = true
                    break
                }
                try {
                    Thread.sleep(18)
                } catch (e: InterruptedException) {
                    failed = true
                    break
                }
            }
        } finally {
            synchronized(trackLock) {
                if (activeTrack === track) activeTrack = null
            }
            try { track.pause() } catch (e: Exception) {}
            try { track.flush() } catch (e: Exception) {}
            try { track.release() } catch (e: Exception) {}
        }

        if (completed) {
            mainHandler.post {
                if (isPlaybackCurrent(id, token)) finishCurrent(notifyDone = true)
            }
        } else if (failed) {
            mainHandler.post {
                if (isPlaybackCurrent(id, token)) finishCurrent(error = true)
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
                // setVoice also applies the voice's locale; calling setLanguage
                // afterwards can reset the selected voice to the engine default.
                tts?.voice = preferred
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
        if (!isInitialized || tts == null) {
            // Never pretend speech played: surface a real TTS failure and let the
            // assistant show an honest error instead of silently continuing.
            val errorId = "pooja_tts_unavailable_${System.nanoTime()}"
            playbackListener?.onSpeechError(errorId)
            onDone?.invoke()
            return
        }
        stopInternal()
        requestAudioFocus()

        val id = "pooja_tts_${System.nanoTime()}"
        currentUtteranceId = id
        currentKind = KIND_SYNTH
        currentStarted = false
        spokenText = text
        onDoneCallback = onDone

        val file = File(appContext.cacheDir, "dream_tts_$id.wav")
        synthFile = file
        val result = try {
            tts?.synthesizeToFile(text, Bundle(), file, synthId(id))
        } catch (e: Exception) {
            TextToSpeech.ERROR
        }
        if (result != TextToSpeech.SUCCESS) {
            deleteSynthFile()
            currentKind = KIND_SYNTH
            fallbackToTextTts(id)
            return
        }
        val timeout = Runnable {
            if (isCurrent(id) && currentKind == KIND_SYNTH) {
                cancelSynthTimeout()
                deleteSynthFile()
                fallbackToTextTts(id)
            }
        }
        synthTimeout = timeout
        mainHandler.postDelayed(timeout, SYNTH_TIMEOUT_MS)
    }

    fun stop() {
        stopInternal()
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
        cancelSynthTimeout()
        val previous = currentUtteranceId
        stopActiveTrack()
        currentUtteranceId = null
        currentKind = KIND_NONE
        currentStarted = false
        onDoneCallback = null
        deleteSynthFile()
        abandonAudioFocus()
        if (previous != null) playbackListener?.onSpeechStop(previous)
        playbackListener = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
            // Ignore shutdown errors from a dead engine.
        }
        try { playbackExecutor.shutdownNow() } catch (e: Exception) {}
    }
}

private const val KIND_NONE = 0
private const val KIND_SYNTH = 1
private const val KIND_PCM = 2
private const val KIND_TTS = 3
