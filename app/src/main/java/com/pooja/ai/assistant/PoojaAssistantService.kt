package com.pooja.ai.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import com.pooja.ai.MainActivity
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.repository.AiTurn
import com.pooja.ai.data.repository.ConversationRepository
import com.pooja.ai.data.repository.SmartAiRouter
import com.pooja.ai.data.settings.SettingsRepository
import com.pooja.ai.data.voice.PoojaVoiceManager
import com.pooja.ai.data.voice.VoicePlaybackListener
import com.pooja.ai.ui.components.MarkdownParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Foreground microphone service that provides hands-free "Hey DREAM / सुनो ड्रीम"
 * wake-word detection, automatic end-of-speech detection, AI replies, TTS,
 * continuous conversation and best-effort barge-in. Listening is always visible
 * via the ongoing notification and in-app indicator, and can be paused/stopped.
 */
class PoojaAssistantService : Service(), RecognitionListener {

    companion object {
        const val ACTION_START = "com.pooja.ai.action.ASSISTANT_START"
        const val ACTION_LISTEN_NOW = "com.pooja.ai.action.ASSISTANT_LISTEN_NOW"
        const val ACTION_PAUSE = "com.pooja.ai.action.ASSISTANT_PAUSE"
        const val ACTION_RESUME = "com.pooja.ai.action.ASSISTANT_RESUME"
        const val ACTION_STOP = "com.pooja.ai.action.ASSISTANT_STOP"
        const val ACTION_CONFIRM = "com.pooja.ai.action.ASSISTANT_CONFIRM"
        const val ACTION_CANCEL = "com.pooja.ai.action.ASSISTANT_CANCEL"
        const val ACTION_REFRESH_CONFIG = "com.pooja.ai.action.ASSISTANT_REFRESH_CONFIG"

        private const val CHANNEL_ID = "pooja_assistant_channel"
        private const val NOTIFICATION_ID = 1101
    }

    private enum class NextAction { WAKE, LISTEN_CONTINUOUS, LISTEN_CONFIRM, LISTEN_CHOICE, STANDBY }

    private lateinit var settings: SettingsRepository
    private lateinit var voice: PoojaVoiceManager
    private lateinit var processor: PhoneCommandProcessor
    private lateinit var router: SmartAiRouter
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val db by lazy { PoojaDatabase.getDatabase(this) }
    private val conversations by lazy { ConversationRepository(db, settings) }
    private val bargeIn by lazy { BargeInDetector(this) { handleBargeIn() } }
    private var activeVoiceConversationId: Long? = null

    private var active = false
    private var paused = false
    private var destroyed = false
    private var mode: AssistantMode = AssistantMode.OFF

    private var recognizer: SpeechRecognizer? = null
    private var usingOnDevice = false
    private var onDeviceFallbackTried = false
    private var suppressCallbacks = false

    private var pendingAction: PendingAction? = null
    private var expectingConfirmation = false
    private var followUpListening = false
    private var lastPartial = ""
    private var speakingToken = 0
    private var ttsFailed = false
    private var timeoutRunnable: Runnable? = null

    private var connectivityCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        processor = PhoneCommandProcessor(this)
        router = SmartAiRouter(settings)
        voice = PoojaVoiceManager(this) { success ->
            if (success) {
                mainHandler.post { configureVoice() }
            }
        }
        // Forward real TTS playback events to the observable assistant state so the
        // avatar lip-sync only ever animates while speech audio is actually playing.
        // PoojaVoiceManager delivers these callbacks on the main thread.
        voice.playbackListener = object : VoicePlaybackListener {
            override fun onSpeechStart(utteranceId: String, text: String) {
                PoojaAssistantState.onTtsStart(text, voice.currentSpeechRate)
            }

            override fun onSpeechRange(utteranceId: String, start: Int, end: Int) {
                PoojaAssistantState.onTtsRange(start, end)
            }

            override fun onSpeechMode(utteranceId: String, mode: String) {
                PoojaAssistantState.onTtsMode(mode)
            }

            override fun onSpeechAmplitude(utteranceId: String, amplitude: Float) {
                PoojaAssistantState.onTtsAmplitude(amplitude)
            }

            override fun onSpeechDone(utteranceId: String) {
                PoojaAssistantState.onTtsFinished()
            }

            override fun onSpeechError(utteranceId: String) {
                PoojaAssistantState.onTtsFinished()
                if (active && !paused && !destroyed) {
                    ttsFailed = true
                    updateMode(
                        AssistantMode.ERROR,
                        "आवाज़ (TTS) चल नहीं सकी — जवाब स्क्रीन पर लिखा है। Settings > Voice Settings में Voice Test करें।"
                    )
                }
            }

            override fun onSpeechStop(utteranceId: String?) {
                PoojaAssistantState.onTtsFinished()
            }
        }
        createNotificationChannel()
        registerConnectivity()
        PoojaAssistantState.online = processor.isOnline()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START

        if (action == ACTION_STOP) {
            shutdownAssistant()
            return START_NOT_STICKY
        }

        if (!AssistantLauncher.hasMicPermission(this)) {
            PoojaAssistantState.serviceActive = false
            PoojaAssistantState.mode = AssistantMode.ERROR
            PoojaAssistantState.recognitionActive = false
            PoojaAssistantState.statusText = "Microphone permission नहीं मिली। Home पर 'Microphone अनुमति दें' दबाएँ।"
            stopSelf()
            return START_NOT_STICKY
        }

        if (!active) {
            try {
                startForegroundWithMic()
            } catch (e: Exception) {
                PoojaAssistantState.serviceActive = false
                PoojaAssistantState.mode = AssistantMode.ERROR
                PoojaAssistantState.recognitionActive = false
                PoojaAssistantState.statusText = "Foreground microphone service शुरू नहीं हो सकी: ${e.localizedMessage ?: "अनुमति/सीमा"}"
                stopSelf()
                return START_NOT_STICKY
            }
            active = true
            destroyed = false
            paused = false
            PoojaAssistantState.serviceActive = true
            PoojaAssistantState.isPaused = false
        }

        when (action) {
            ACTION_START -> {
                refreshSettings()
                if (settings.isWakeWordEnabled()) startWakeListening() else standby()
            }
            ACTION_LISTEN_NOW -> {
                paused = false
                PoojaAssistantState.isPaused = false
                refreshSettings()
                pendingAction = null
                expectingConfirmation = false
                PoojaAssistantState.pendingPrompt = null
                startCommandListening(followUp = false)
            }
            ACTION_PAUSE -> pauseAssistant()
            ACTION_RESUME -> resumeAssistant()
            ACTION_CONFIRM -> confirmPendingFromUi()
            ACTION_CANCEL -> cancelPendingAction()
            ACTION_REFRESH_CONFIG -> applyConfigChange()
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (isInitialized() && !settings.isAlwaysReadyMode()) {
            shutdownAssistant()
        }
    }

    override fun onDestroy() {
        destroyed = true
        active = false
        mainHandler.removeCallbacksAndMessages(null)
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
        speakingToken++
        try { bargeIn.stop() } catch (e: Exception) {}
        try { voice.stop() } catch (e: Exception) {}
        try { voice.shutdown() } catch (e: Exception) {}
        try { destroyRecognizer() } catch (e: Exception) {}
        unregisterConnectivity()
        serviceScope.cancel()
        PoojaAssistantState.recognitionActive = false
        if (PoojaAssistantState.serviceActive) {
            PoojaAssistantState.resetToOff()
        }
        super.onDestroy()
    }

    private fun isInitialized(): Boolean = ::settings.isInitialized

    // ===================== setup / notification =====================

    private fun refreshSettings() {
        PoojaAssistantState.wakeWordEnabled = settings.isWakeWordEnabled()
        PoojaAssistantState.continuousConversation = settings.isContinuousConversation()
        configureVoice()
    }

    private fun configureVoice() {
        voice.configure(
            settings.getVoiceGender(),
            settings.getSpeechRate(),
            settings.getVoicePitch(),
            settings.getVoiceName()
        )
    }

    private fun applyConfigChange() {
        refreshSettings()
        if (!active || paused) return
        if (!settings.isWakeWordEnabled()) {
            if (mode == AssistantMode.WAKE_WORD) standby()
        } else if (mode == AssistantMode.OFF && PoojaAssistantState.pendingPrompt == null) {
            startWakeListening()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "DREAM AI Assistant",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "DREAM AI hands-free listening और Assistant स्थिति"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun actionPending(requestCode: Int, action: String): PendingIntent =
            PendingIntent.getService(
                this,
                requestCode,
                Intent(this, PoojaAssistantService::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val stateLine = when {
            paused -> "Listening Paused • माइक बंद है"
            PoojaAssistantState.pendingPrompt != null -> "Confirmation का इंतज़ार"
            mode == AssistantMode.LISTENING -> if (PoojaAssistantState.isListeningNow) {
                "सुन रही हूँ — ${AssistantGreeting.LISTENING}"
            } else {
                AssistantGreeting.IDLE
            }
            mode == AssistantMode.SPEAKING -> "बोल रही हूँ..."
            mode == AssistantMode.THINKING || mode == AssistantMode.UNDERSTANDING -> "सोच रही हूँ..."
            mode == AssistantMode.WAKE_WORD -> "Wake Word का इंतज़ार: \"Hey DREAM\" / \"सुनो ड्रीम\""
            mode == AssistantMode.ERROR -> "त्रुटि — ऐप खोलें"
            else -> PoojaAssistantState.statusForUi()
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("DREAM AI • ${PoojaAssistantState.modeLabel()}")
            .setContentText(stateLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(stateLine))
            .setContentIntent(contentPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (paused) {
            builder.addAction(0, "Resume", actionPending(2, ACTION_RESUME))
        } else {
            builder.addAction(0, "Pause", actionPending(1, ACTION_PAUSE))
            builder.addAction(0, "Listen", actionPending(3, ACTION_LISTEN_NOW))
        }
        builder.addAction(0, "Stop", actionPending(4, ACTION_STOP))
        return builder.build()
    }

    private fun updateNotification() {
        if (!active || destroyed) return
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            // Notification permission may be denied on Android 13+; foreground service still works.
        }
    }

    private fun startForegroundWithMic() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun registerConnectivity() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    mainHandler.post {
                        PoojaAssistantState.online = true
                        if (active && !paused && mode == AssistantMode.ERROR && settings.isWakeWordEnabled()) {
                            startWakeListening()
                        }
                    }
                }

                override fun onLost(network: Network) {
                    mainHandler.post {
                        if (isInitialized()) {
                            PoojaAssistantState.online = processor.isOnline()
                        }
                    }
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            connectivityCallback = callback
        } catch (e: Exception) {
            // Connectivity updates are best-effort.
        }
    }

    private fun unregisterConnectivity() {
        try {
            connectivityCallback?.let {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(it)
            }
        } catch (e: Exception) {
            // ignore
        }
        connectivityCallback = null
    }

    // ===================== state helpers =====================

    /** True only while a real SpeechRecognizer session is running (startListening succeeded). */
    private fun setRecognitionActive(activeNow: Boolean) {
        if (PoojaAssistantState.recognitionActive != activeNow) {
            PoojaAssistantState.recognitionActive = activeNow
            updateNotification()
        }
    }

    private fun updateMode(newMode: AssistantMode, status: String) {
        mode = newMode
        PoojaAssistantState.mode = newMode
        // Every mode transition invalidates the prior recognizer session; beginRecognition()
        // sets this back to true only after startListening() actually succeeds.
        PoojaAssistantState.recognitionActive = false
        PoojaAssistantState.statusText = status
        when (newMode) {
            AssistantMode.LISTENING, AssistantMode.UNDERSTANDING, AssistantMode.THINKING ->
                PoojaAssistantState.expression = AvatarExpressions.ATTENTIVE
            AssistantMode.ERROR -> PoojaAssistantState.expression = AvatarExpressions.EMPATHETIC
            AssistantMode.OFF, AssistantMode.WAKE_WORD -> PoojaAssistantState.expression = AvatarExpressions.NEUTRAL
            AssistantMode.SPEAKING -> {
                // Expression is selected from the real exchange in finishReply()
                // and intentionally preserved while speaking.
            }
        }
        updateNotification()
    }

    private fun clearTimeout() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
    }

    // ===================== recognizer =====================

    private fun ensureRecognizer() {
        if (recognizer != null) return
        val preferOffline = settings.isOfflineSpeechPreferred()
        val canUseOnDevice = Build.VERSION.SDK_INT >= 31 &&
            preferOffline &&
            !onDeviceFallbackTried &&
            try {
                SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
            } catch (e: Exception) {
                false
            }
        try {
            recognizer = if (canUseOnDevice) {
                usingOnDevice = true
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            } else {
                usingOnDevice = false
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            recognizer?.setRecognitionListener(this)
            PoojaAssistantState.recognizerInfo = if (usingOnDevice) {
                "Android On-device Speech Recognition (ऑफ़लाइन प्राथमिकता)"
            } else {
                "Android Speech Recognizer"
            }
        } catch (e: Exception) {
            recognizer = null
            usingOnDevice = false
        }
    }

    private fun destroyRecognizer() {
        setRecognitionActive(false)
        try {
            recognizer?.setRecognitionListener(null)
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (e: Exception) {
            // ignore
        }
        recognizer = null
        usingOnDevice = false
    }

    private fun recreateStandardRecognizer() {
        setRecognitionActive(false)
        try {
            recognizer?.setRecognitionListener(null)
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (e: Exception) {
            // ignore
        }
        recognizer = null
        usingOnDevice = false
        onDeviceFallbackTried = true
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer?.setRecognitionListener(this)
            PoojaAssistantState.recognizerInfo = "Android Speech Recognizer"
        } catch (e: Exception) {
            recognizer = null
        }
    }

    private fun buildRecognizerIntent(forWake: Boolean, followUp: Boolean): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, settings.isOfflineSpeechPreferred())
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                if (forWake) "Hey DREAM / सुनो ड्रीम" else "DREAM AI सुन रही है..."
            )
            // Silence/noise timeouts are read by Google's recognizer implementation.
            putExtra("android.speech.extras.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS", if (followUp) 1200L else 1500L)
            putExtra("android.speech.extras.SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS", if (followUp) 1000L else 1300L)
            putExtra("android.speech.extras.SPEECH_INPUT_MINIMUM_LENGTH_MILLIS", 700L)
        }
    }

    private fun beginRecognition(targetMode: AssistantMode, followUp: Boolean = false) {
        if (!active || paused || destroyed) return
        if (!AssistantLauncher.hasMicPermission(this)) {
            updateMode(AssistantMode.ERROR, "Microphone permission नहीं है।")
            return
        }
        mainHandler.removeCallbacksAndMessages(null)
        clearTimeout()
        followUpListening = followUp
        suppressCallbacks = true
        // Between now and the delayed startListening() no microphone recognition is running.
        setRecognitionActive(false)
        try {
            recognizer?.cancel()
        } catch (e: Exception) {
            // ignore
        }
        mainHandler.postDelayed({
            if (!active || paused || destroyed || mode != targetMode) return@postDelayed
            ensureRecognizer()
            suppressCallbacks = false
            lastPartial = ""
            try {
                recognizer?.startListening(buildRecognizerIntent(targetMode == AssistantMode.WAKE_WORD, followUp))
                // Only a successful startListening() means recognition is truly active.
                setRecognitionActive(true)
                scheduleListenTimeout(targetMode, followUp)
            } catch (e: Exception) {
                suppressCallbacks = false
                setRecognitionActive(false)
                onRecognitionProblem(targetMode, lookForWake = targetMode == AssistantMode.WAKE_WORD)
            }
        }, 220)
    }

    private fun scheduleListenTimeout(targetMode: AssistantMode, followUp: Boolean) {
        clearTimeout()
        val timeoutMs = when {
            targetMode == AssistantMode.WAKE_WORD -> 15000L
            followUp -> 9000L
            else -> 13000L
        }
        val runnable = Runnable {
            if (!active || paused || destroyed || mode != targetMode) return@Runnable
            if (targetMode == AssistantMode.LISTENING && lastPartial.isNotBlank()) {
                val partial = lastPartial
                lastPartial = ""
                suppressCallbacks = true
                try { recognizer?.cancel() } catch (e: Exception) {}
                handleFinalTranscript(partial)
            } else {
                setRecognitionActive(false)
                onRecognitionProblem(targetMode, lookForWake = targetMode == AssistantMode.WAKE_WORD)
            }
        }
        timeoutRunnable = runnable
        mainHandler.postDelayed(runnable, timeoutMs)
    }

    /** Schedules (or replaces) a restart of recognition in [targetMode]. */
    private fun scheduleRecognitionRestart(targetMode: AssistantMode, delayMs: Long) {
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.postDelayed({
            if (!active || paused || destroyed) return@postDelayed
            if (targetMode == AssistantMode.WAKE_WORD) {
                if (settings.isWakeWordEnabled()) {
                    updateMode(AssistantMode.WAKE_WORD, "Wake Word का इंतज़ार: \"Hey DREAM\" / \"सुनो ड्रीम\"")
                    beginRecognition(AssistantMode.WAKE_WORD)
                } else {
                    standby()
                }
            } else {
                updateMode(AssistantMode.LISTENING, "सुन रही हूँ...")
                beginRecognition(AssistantMode.LISTENING, followUp = followUpListening)
            }
        }, delayMs)
    }

    private fun onRecognitionProblem(targetMode: AssistantMode, lookForWake: Boolean) {
        if (!active || paused || destroyed) return
        setRecognitionActive(false)
        suppressCallbacks = true
        if (targetMode == AssistantMode.WAKE_WORD) {
            if (settings.isWakeWordEnabled()) {
                scheduleRecognitionRestart(AssistantMode.WAKE_WORD, if (PoojaAssistantState.online) 700L else 2500L)
            } else {
                standby()
            }
            return
        }
        // Listening mode problem / silence
        val hadSpeech = lastPartial.isNotBlank()
        lastPartial = ""
        if (hadSpeech) {
            // handled elsewhere; safety net
        }
        if (expectingConfirmation && pendingAction != null) {
            finishReply(
                "मुझे समझ नहीं आया। कृपया 'हाँ' या 'नहीं' बोलिए, या स्क्रीन पर Confirm/Cancel दबाइए।",
                "Confirmation",
                nextOverride = NextAction.LISTEN_CONFIRM
            )
            return
        }
        if (processor.hasPendingChoice()) {
            processor.clearPendingChoice()
        }
        if (followUpListening && !hadSpeech) {
            // Follow-up window ended with silence: go back to wake word silently.
            if (settings.isWakeWordEnabled()) {
                startWakeListening()
            } else {
                standby()
            }
            return
        }
        finishReply(
            "मुझे कुछ सुनाई नहीं दिया। \"Hey DREAM\" या \"सुनो ड्रीम\" बोलकर फिर बोलिए।",
            "Speech Recognition",
            nextOverride = NextAction.WAKE
        )
    }

    private fun handleRecognizerError(error: Int) {
        if (!active || paused || destroyed) return
        setRecognitionActive(false)
        if (usingOnDevice && !onDeviceFallbackTried) {
            val shouldFallback = error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                error == SpeechRecognizer.ERROR_NETWORK ||
                error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                error == SpeechRecognizer.ERROR_SERVER ||
                error == SpeechRecognizer.ERROR_AUDIO ||
                error == SpeechRecognizer.ERROR_CLIENT
            if (shouldFallback) {
                val currentMode = mode
                recreateStandardRecognizer()
                if (currentMode == AssistantMode.WAKE_WORD) {
                    scheduleRecognitionRestart(AssistantMode.WAKE_WORD, 350)
                } else if (currentMode == AssistantMode.LISTENING) {
                    scheduleRecognitionRestart(AssistantMode.LISTENING, 350)
                }
                return
            }
        }
        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            if (mode == AssistantMode.LISTENING && lastPartial.isNotBlank()) {
                val partial = lastPartial
                lastPartial = ""
                handleFinalTranscript(partial)
                return
            }
            if (mode == AssistantMode.LISTENING) {
                onRecognitionProblem(AssistantMode.LISTENING, false)
                return
            }
            if (mode == AssistantMode.WAKE_WORD) {
                onRecognitionProblem(AssistantMode.WAKE_WORD, true)
                return
            }
        }
        if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
            error == SpeechRecognizer.ERROR_SERVER
        ) {
            PoojaAssistantState.online = processor.isOnline()
            if (!PoojaAssistantState.online) {
                // Offline and no usable offline recognizer: wait for connectivity instead of looping.
                suppressCallbacks = true
                updateMode(
                    AssistantMode.ERROR,
                    "Offline Speech Recognition उपलब्ध नहीं। फोन की Settings में Google Hindi offline speech model install करें, या इंटरनेट चालू होने का इंतज़ार करें।"
                )
                return
            }
        }
        if (mode == AssistantMode.WAKE_WORD) {
            onRecognitionProblem(AssistantMode.WAKE_WORD, true)
        } else if (mode == AssistantMode.LISTENING) {
            onRecognitionProblem(AssistantMode.LISTENING, false)
        }
    }

    // ===================== RecognitionListener =====================

    override fun onReadyForSpeech(params: Bundle?) {
        if (suppressCallbacks) return
    }

    override fun onBeginningOfSpeech() {
        if (suppressCallbacks) return
    }

    override fun onRmsChanged(rmsdB: Float) {}

    override fun onBufferReceived(buffer: ByteArray?) {}

    override fun onEndOfSpeech() {
        if (suppressCallbacks) return
    }

    override fun onError(error: Int) {
        if (suppressCallbacks) return
        clearTimeout()
        setRecognitionActive(false)
        handleRecognizerError(error)
    }

    override fun onResults(results: Bundle?) {
        if (suppressCallbacks) return
        clearTimeout()
        setRecognitionActive(false)
        val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        if (mode == AssistantMode.WAKE_WORD) {
            val (detected, remainder) = detectWakeWord(texts)
            if (detected) {
                if (remainder.isBlank()) {
                    startCommandListening(followUp = false)
                } else {
                    PoojaAssistantState.userText = remainder
                    handleFinalTranscript(remainder)
                }
            } else if (settings.isWakeWordEnabled()) {
                scheduleRecognitionRestart(AssistantMode.WAKE_WORD, 450)
            }
        } else if (mode == AssistantMode.LISTENING) {
            val spoken = texts.firstOrNull { it.isNotBlank() } ?: lastPartial
            lastPartial = ""
            if (spoken.isBlank()) {
                onRecognitionProblem(AssistantMode.LISTENING, false)
            } else {
                handleFinalTranscript(spoken)
            }
        }
    }

    override fun onPartialResults(partialResults: Bundle?) {
        if (suppressCallbacks) return
        if (mode != AssistantMode.LISTENING) return
        val partial = partialResults
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull { it.isNotBlank() }
            ?: return
        lastPartial = partial
        PoojaAssistantState.userText = partial
        // Reset timeout as the user is still speaking.
        clearTimeout()
        val timeoutMs = if (followUpListening) 9000L else 13000L
        val targetMode = mode
        val runnable = Runnable {
            if (!active || paused || destroyed || mode != targetMode) return@Runnable
            if (lastPartial.isNotBlank()) {
                val text = lastPartial
                lastPartial = ""
                suppressCallbacks = true
                setRecognitionActive(false)
                try { recognizer?.cancel() } catch (e: Exception) {}
                handleFinalTranscript(text)
            } else {
                setRecognitionActive(false)
                onRecognitionProblem(AssistantMode.LISTENING, false)
            }
        }
        timeoutRunnable = runnable
        mainHandler.postDelayed(runnable, timeoutMs)
    }

    override fun onEvent(eventType: Int, params: Bundle?) {}

    private fun detectWakeWord(results: List<String>): Pair<Boolean, String> {
        val phrases = listOf(
            // DREAM AI wake phrases
            "hey dream", "hey dream ai", "ok dream", "okay dream", "hello dream", "hi dream",
            "सुनो ड्रीम", "हे ड्रीम", "अरे ड्रीम", "ड्रीम सुनो", "suno dream", "sun lo dream",
            // Legacy POOJA wake phrases kept for backward compatibility
            "hey pooja", "hey puja", "ok pooja", "okay pooja", "hello pooja", "hi pooja",
            "सुनो पूजा", "हे पूजा", "अरे पूजा", "पूजा सुनो", "suno pooja", "sun lo pooja"
        )
        for (raw in results) {
            val norm = raw.lowercase(Locale("hi", "IN"))
                .replace(Regex("[।,.!?]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (norm.isBlank()) continue
            for (phrase in phrases) {
                val idx = norm.indexOf(phrase)
                if (idx >= 0) {
                    val remainder = norm.substring(idx + phrase.length).trim(' ', ',', '-', ':')
                    return Pair(true, remainder)
                }
            }
            // Addressing "DREAM" / "ड्रीम" (or legacy "पूजा"/"pooja") directly is also a wake phrase.
            for (single in listOf("dream", "ड्रीम", "पूजा", "pooja", "puja")) {
                if (norm == single) return Pair(true, "")
                if (norm.startsWith("$single ")) {
                    return Pair(true, norm.substring(single.length).trim())
                }
            }
        }
        return Pair(false, "")
    }

    // ===================== conversation flow =====================

    private fun startWakeListening() {
        if (!active || paused || destroyed) return
        if (!settings.isWakeWordEnabled()) {
            standby()
            return
        }
        cancelSpeechAndBargeIn()
        PoojaAssistantState.pendingPrompt = pendingAction?.let { PoojaAssistantState.pendingPrompt }
        updateMode(AssistantMode.WAKE_WORD, "Wake Word का इंतज़ार: \"Hey DREAM\" / \"सुनो ड्रीम\"")
        beginRecognition(AssistantMode.WAKE_WORD)
    }

    private fun standby() {
        clearTimeout()
        cancelSpeechAndBargeIn()
        suppressCallbacks = true
        try { recognizer?.cancel() } catch (e: Exception) {}
        updateMode(
            AssistantMode.OFF,
            "Standby — Wake Word बंद है। \"बोलिए\" दबाकर माइक से पूछें।"
        )
    }

    private fun startCommandListening(followUp: Boolean) {
        if (!active || paused || destroyed) return
        cancelSpeechAndBargeIn()
        expectingConfirmation = pendingAction != null
        PoojaAssistantState.userText = ""
        lastPartial = ""
        updateMode(
            AssistantMode.LISTENING,
            if (followUp) "और कुछ? बोलिए, मैं सुन रही हूँ..." else "सुन रही हूँ..."
        )
        beginRecognition(AssistantMode.LISTENING, followUp)
    }

    private fun cancelSpeechAndBargeIn() {
        setRecognitionActive(false)
        speakingToken++
        try { bargeIn.stop() } catch (e: Exception) {}
        // Stop real TTS playback too so a Listen press / standby / wake switch
        // during speech cannot leave audio and lip-sync running.
        try { voice.stop() } catch (e: Exception) {}
    }

    private fun handleBargeIn() {
        if (!active || paused || destroyed || mode != AssistantMode.SPEAKING) return
        speakingToken++
        try { bargeIn.stop() } catch (e: Exception) {}
        voice.stop()
        expectingConfirmation = pendingAction != null
        PoojaAssistantState.userText = ""
        lastPartial = ""
        updateMode(AssistantMode.LISTENING, "सुन रही हूँ...")
        beginRecognition(AssistantMode.LISTENING, followUp = true)
    }

    private fun handleFinalTranscript(text: String) {
        val cleaned = text.trim()
        if (cleaned.isBlank()) return
        PoojaAssistantState.userText = cleaned
        if (expectingConfirmation && pendingAction != null) {
            val n = cleaned.lowercase(Locale("hi", "IN"))
            val noWords = listOf("नहीं", "नही", "मत करो", "मत कर", "रद्द", "कैंसिल", "cancel", "रहने दो", "छोड़ो", "छोडो", "no ")
            val yesWords = listOf("हाँ", "हां", "haan", "yes", "ठीक है", "ठीक", "कर दो", "करदो", "confirm", "कन्फर्म", "बिल्कुल", "जरूर", "ज़रूर")
            val isNo = noWords.any { n.contains(it) } || n.trim() == "no"
            val isYes = yesWords.any { n.contains(it) }
            if (isYes && !isNo) {
                mainHandler.post { executePendingAction() }
                return
            }
            if (isNo) {
                cancelPendingAction()
                return
            }
            // Unclear answer: drop the old pending action and treat as a new request.
            pendingAction = null
            expectingConfirmation = false
            PoojaAssistantState.pendingPrompt = null
        }
        processUserText(cleaned)
    }

    private fun processUserText(text: String) {
        clearTimeout()
        suppressCallbacks = true
        updateMode(AssistantMode.UNDERSTANDING, "समझ रही हूँ...")
        serviceScope.launch {
            try {
                val conversationId = withContext(Dispatchers.IO) {
                    conversations.ensureActiveConversation().id
                }
                activeVoiceConversationId = conversationId
                withContext(Dispatchers.IO) {
                    conversations.appendMessage(conversationId, "user", text)
                }
                val memoryDao = db.memoryDao()
                val savedPreference = try {
                    withContext(Dispatchers.IO) { MemoryHelper.autoSavePreference(memoryDao, text) }
                } catch (e: Exception) {
                    null
                }
                val prefix = if (savedPreference != null) "याद रख लिया! " else ""

                // Explicit provider directives like "DeepSeek से पूछो कि ..." go to AI,
                // not to the offline phone-command processor.
                val routed = RequestRouter.extractProviderDirective(text)
                val providerOverride = routed.provider
                val effectivePrompt = routed.cleanedPrompt.ifBlank { text }
                val outcome = if (providerOverride == null) processor.handle(text) else null
                when (outcome) {
                    is CommandOutcome.Confirm -> {
                        pendingAction = outcome.action
                        expectingConfirmation = true
                        PoojaAssistantState.pendingPrompt = outcome.prompt
                        PoojaAssistantState.replyText = outcome.prompt
                        PoojaAssistantState.providerInfo = "Phone Commands"
                        withContext(Dispatchers.IO) {
                            conversations.appendMessage(conversationId, "assistant", outcome.prompt, "Phone Commands")
                        }
                        speakAndThen(outcome.prompt, NextAction.LISTEN_CONFIRM)
                    }
                    is CommandOutcome.Reply -> {
                        finishReply(prefix + outcome.text, "Phone Commands", conversationId = conversationId)
                    }
                    null -> {
                        PoojaAssistantState.online = processor.isOnline()
                        if (!PoojaAssistantState.online) {
                            val reply = prefix + OfflineResponder.respond(effectivePrompt)
                            finishReply(reply, "Offline Mode", conversationId = conversationId)
                        } else {
                            updateMode(AssistantMode.THINKING, "सोच रही हूँ...")
                            val historyEntities = withContext(Dispatchers.IO) {
                                conversations.messagesOnce(conversationId)
                            }
                            // Exclude the just-inserted current user message from history.
                            val history = historyEntities.dropLast(1).takeLast(30).map {
                                AiTurn(
                                    role = if (it.role == "user") "user" else "assistant",
                                    text = it.text
                                )
                            }
                            val memoryContext = try {
                                withContext(Dispatchers.IO) { MemoryHelper.buildMemoryContext(memoryDao) }
                            } catch (e: Exception) {
                                ""
                            }
                            val result = router.sendMessage(
                                prompt = effectivePrompt,
                                history = history,
                                memoryContext = memoryContext,
                                providerOverride = providerOverride,
                                onStage = { stage ->
                                    if (active && !paused && !destroyed) {
                                        PoojaAssistantState.statusText = stage
                                        updateNotification()
                                    }
                                }
                            )
                            result.fold(
                                onSuccess = { reply ->
                                    val info = buildString {
                                        append(reply.provider.label)
                                        append(" • ")
                                        append(reply.model)
                                        if (reply.searchedWeb) append(" • Web Search")
                                    }
                                    finishReply(prefix + reply.text, info, conversationId = conversationId)
                                },
                                onFailure = { error ->
                                    finishReply(
                                        prefix + "माफ़ कीजिए, अभी जवाब नहीं मिल सका: ${error.localizedMessage ?: "AI request विफल रही"}",
                                        "Error",
                                        conversationId = conversationId
                                    )
                                }
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                finishReply(
                    "माफ़ कीजिए, कुछ गड़बड़ हो गई: ${e.localizedMessage ?: "अज्ञात त्रुटि"}",
                    "Error"
                )
            }
        }
    }

    private fun finishReply(
        reply: String,
        providerInfo: String,
        nextOverride: NextAction? = null,
        conversationId: Long? = activeVoiceConversationId
    ) {
        PoojaAssistantState.replyText = reply
        PoojaAssistantState.providerInfo = providerInfo
        PoojaAssistantState.expression = ConversationToneAnalyzer.expressionFor(
            PoojaAssistantState.userText,
            reply
        )
        serviceScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val cid = conversationId ?: conversations.ensureActiveConversation().id
                    conversations.appendMessage(cid, "assistant", reply, providerInfo)
                }
            } catch (e: Exception) {
                // Chat persistence is best-effort.
            }
        }
        val next = nextOverride ?: when {
            pendingAction != null -> NextAction.LISTEN_CONFIRM
            processor.hasPendingChoice() -> NextAction.LISTEN_CHOICE
            settings.isContinuousConversation() -> NextAction.LISTEN_CONTINUOUS
            settings.isWakeWordEnabled() -> NextAction.WAKE
            else -> NextAction.STANDBY
        }
        speakAndThen(reply, next)
    }

    private fun speakAndThen(text: String, next: NextAction) {
        clearTimeout()
        cancelSpeechAndBargeIn()
        suppressCallbacks = true
        try { recognizer?.cancel() } catch (e: Exception) {}

        if (!settings.isVoiceOutputEnabled()) {
            mainHandler.postDelayed({ handleNextAction(next) }, 450)
            return
        }
        if (settings.isBargeInEnabled()) {
            bargeIn.start(serviceScope)
        }
        updateMode(AssistantMode.SPEAKING, "बोल रही हूँ...")
        val token = ++speakingToken
        ttsFailed = false
        configureVoice()
        val speechText = MarkdownParser.toPlainSpeech(text).ifBlank { text }
        mainHandler.post {
            voice.speak(speechText) {
                mainHandler.post {
                    if (token == speakingToken && active && !paused && !destroyed) {
                        try { bargeIn.stop() } catch (e: Exception) {}
                        if (ttsFailed) {
                            // Keep the honest TTS error visible; do not continue as
                            // if the reply had been spoken or auto-listen immediately.
                            ttsFailed = false
                        } else {
                            handleNextAction(next)
                        }
                    }
                }
            }
        }
    }

    private fun handleNextAction(next: NextAction) {
        if (!active || paused || destroyed) return
        when (next) {
            NextAction.WAKE -> {
                if (settings.isWakeWordEnabled()) startWakeListening() else standby()
            }
            NextAction.LISTEN_CONTINUOUS -> {
                if (settings.isContinuousConversation()) {
                    startCommandListening(followUp = true)
                } else if (settings.isWakeWordEnabled()) {
                    startWakeListening()
                } else {
                    standby()
                }
            }
            NextAction.LISTEN_CONFIRM -> {
                if (pendingAction != null) {
                    expectingConfirmation = true
                    updateMode(AssistantMode.LISTENING, "हाँ या नहीं बोलिए...")
                    beginRecognition(AssistantMode.LISTENING, followUp = true)
                } else if (settings.isContinuousConversation()) {
                    startCommandListening(followUp = true)
                } else if (settings.isWakeWordEnabled()) {
                    startWakeListening()
                } else {
                    standby()
                }
            }
            NextAction.LISTEN_CHOICE -> {
                if (processor.hasPendingChoice()) {
                    // A duplicate-contact question must be answered even when
                    // continuous conversation is disabled.
                    updateMode(AssistantMode.LISTENING, "नाम या नंबर बोलिए...")
                    beginRecognition(AssistantMode.LISTENING, followUp = true)
                } else if (settings.isContinuousConversation()) {
                    startCommandListening(followUp = true)
                } else if (settings.isWakeWordEnabled()) {
                    startWakeListening()
                } else {
                    standby()
                }
            }
            NextAction.STANDBY -> standby()
        }
    }

    private fun executePendingAction() {
        val action = pendingAction
        if (action == null) {
            if (settings.isContinuousConversation()) startCommandListening(true) else startWakeListening()
            return
        }
        pendingAction = null
        expectingConfirmation = false
        PoojaAssistantState.pendingPrompt = null
        clearTimeout()
        suppressCallbacks = true
        updateMode(AssistantMode.THINKING, "कर रही हूँ...")
        serviceScope.launch {
            try {
                val conversationId = withContext(Dispatchers.IO) {
                    conversations.ensureActiveConversation().id
                }
                activeVoiceConversationId = conversationId
                withContext(Dispatchers.IO) {
                    conversations.appendMessage(conversationId, "user", "हाँ, Confirm")
                }
                val result = processor.executePending(action)
                finishReply(result, "Phone Commands", conversationId = conversationId)
            } catch (e: Exception) {
                finishReply("काम पूरा नहीं हो सका: ${e.localizedMessage ?: "अज्ञात त्रुटि"}", "Error")
            }
        }
    }

    private fun confirmPendingFromUi() {
        if (pendingAction == null) return
        clearTimeout()
        cancelSpeechAndBargeIn()
        try { voice.stop() } catch (e: Exception) {}
        if (active && !paused) executePendingAction()
    }

    private fun cancelPendingAction() {
        val hadPending = pendingAction != null || PoojaAssistantState.pendingPrompt != null
        pendingAction = null
        expectingConfirmation = false
        processor.clearPendingChoice()
        PoojaAssistantState.pendingPrompt = null
        if (hadPending) {
            PoojaAssistantState.replyText = "ठीक है, रद्द कर दिया।"
            PoojaAssistantState.providerInfo = "Phone Commands"
        }
        clearTimeout()
        if (!active || paused || destroyed) return
        cancelSpeechAndBargeIn()
        try { voice.stop() } catch (e: Exception) {}
        suppressCallbacks = true
        try { recognizer?.cancel() } catch (e: Exception) {}
        if (settings.isWakeWordEnabled()) startWakeListening() else standby()
    }

    private fun pauseAssistant() {
        paused = true
        PoojaAssistantState.isPaused = true
        setRecognitionActive(false)
        pendingAction = null
        expectingConfirmation = false
        PoojaAssistantState.pendingPrompt = null
        speakingToken++
        clearTimeout()
        mainHandler.removeCallbacksAndMessages(null)
        try { bargeIn.stop() } catch (e: Exception) {}
        try { voice.stop() } catch (e: Exception) {}
        suppressCallbacks = true
        try { recognizer?.cancel() } catch (e: Exception) {}
        updateMode(
            AssistantMode.OFF,
            "Listening Paused — माइक बंद है। Resume दबाकर फिर चालू करें।"
        )
    }

    private fun resumeAssistant() {
        if (!active || !PoojaAssistantState.serviceActive) return
        paused = false
        PoojaAssistantState.isPaused = false
        refreshSettings()
        if (settings.isWakeWordEnabled()) startWakeListening() else standby()
    }

    private fun shutdownAssistant() {
        if (!::settings.isInitialized) {
            stopSelf()
            return
        }
        active = false
        paused = false
        speakingToken++
        clearTimeout()
        mainHandler.removeCallbacksAndMessages(null)
        try { bargeIn.stop() } catch (e: Exception) {}
        try { voice.stop() } catch (e: Exception) {}
        suppressCallbacks = true
        setRecognitionActive(false)
        try { destroyRecognizer() } catch (e: Exception) {}
        pendingAction = null
        expectingConfirmation = false
        processor.clearPendingChoice()
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (e: Exception) {
            // ignore
        }
        PoojaAssistantState.resetToOff()
        stopSelf()
    }
}
