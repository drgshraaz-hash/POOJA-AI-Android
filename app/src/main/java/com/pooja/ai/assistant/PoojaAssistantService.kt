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
import android.util.Log
import androidx.core.app.NotificationCompat
import com.pooja.ai.MainActivity
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.localai.LocalAiManager
import com.pooja.ai.data.repository.AiTurn
import com.pooja.ai.data.repository.ConversationRepository
import com.pooja.ai.data.repository.SmartAiRouter
import com.pooja.ai.data.settings.AiProvider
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
        private const val TAG = "PoojaVoice"
    }

    private enum class NextAction { WAKE, LISTEN_CONTINUOUS, LISTEN_CONFIRM, LISTEN_CHOICE, STANDBY }

    private lateinit var settings: SettingsRepository
    private lateinit var voice: PoojaVoiceManager
    private lateinit var processor: PhoneCommandProcessor
    private lateinit var router: SmartAiRouter
    private lateinit var localAiManager: LocalAiManager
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
    /** Invalidate stale completion callbacks from older recognizer sessions. */
    private var recognizerToken = 0L
    private var startToken = 0
    private var restartToken = 0
    private var scheduledStartRunnable: Runnable? = null
    private var scheduledRestartRunnable: Runnable? = null
    private var timeoutRunnable: Runnable? = null
    private var endOfSpeechRunnable: Runnable? = null
    private var recognizerBusyCount = 0

    private var pendingAction: PendingAction? = null
    private var expectingConfirmation = false
    private var followUpListening = false
    private var lastPartial = ""
    private var speakingToken = 0
    private var ttsFailed = false

    private var connectivityCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        processor = PhoneCommandProcessor(this)
        localAiManager = LocalAiManager(this)
        router = SmartAiRouter(settings, localAiManager = localAiManager)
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
                Log.d(TAG, "tts start utterance=$utteranceId chars=${text.length}")
                PoojaAssistantState.onTtsStart(text, voice.currentSpeechRate)
            }

            override fun onSpeechRange(utteranceId: String, start: Int, end: Int) {
                PoojaAssistantState.onTtsRange(start, end)
            }

            override fun onSpeechMode(utteranceId: String, mode: String) {
                Log.d(TAG, "tts mode utterance=$utteranceId mode=$mode")
                PoojaAssistantState.onTtsMode(mode)
            }

            override fun onSpeechAmplitude(utteranceId: String, amplitude: Float) {
                PoojaAssistantState.onTtsAmplitude(amplitude)
            }

            override fun onSpeechDone(utteranceId: String) {
                Log.d(TAG, "tts done utterance=$utteranceId")
                PoojaAssistantState.onTtsFinished()
            }

            override fun onSpeechError(utteranceId: String) {
                Log.w(TAG, "tts error utterance=$utteranceId")
                PoojaAssistantState.onTtsFinished()
                if (active && !paused && !destroyed) {
                    ttsFailed = true
                    recordError("TTS playback failed ($utteranceId)")
                    updateMode(
                        AssistantMode.ERROR,
                        "आवाज़ (TTS) चल नहीं सकी — जवाब स्क्रीन पर लिखा है। Settings > Voice Settings में Voice Test करें।"
                    )
                }
            }

            override fun onSpeechStop(utteranceId: String?) {
                Log.d(TAG, "tts stop utterance=$utteranceId")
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
        logRecognition("destroy")
        cancelScheduledRecognition()
        speakingToken++
        try { bargeIn.stop() } catch (e: Exception) {}
        try { voice.stop() } catch (e: Exception) {}
        try { voice.shutdown() } catch (e: Exception) {}
        try { destroyRecognizer() } catch (e: Exception) {}
        unregisterConnectivity()
        if (::localAiManager.isInitialized) {
            try { localAiManager.cancel() } catch (ignored: Exception) {}
            try { localAiManager.close() } catch (ignored: Exception) {}
        }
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
                        if (isInitialized() && active && !paused && !destroyed && mode == AssistantMode.ERROR) {
                            Log.d(TAG, "network available — retrying recognition")
                            if (settings.isWakeWordEnabled()) {
                                startWakeListening()
                            } else if (settings.isContinuousConversation()) {
                                startCommandListening(followUp = true)
                            }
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

    private fun recordError(message: String) {
        PoojaAssistantState.lastError = message
        Log.w(TAG, "error: $message")
    }

    private fun logRecognition(event: String, detail: String = "") {
        val continuous = if (::settings.isInitialized) settings.isContinuousConversation() else false
        val line = "recognition[$event] mode=$mode active=$active paused=$paused destroyed=$destroyed " +
            "session=$recognizerToken continuous=$continuous " +
            "recognizerActive=${PoojaAssistantState.recognitionActive}" +
            if (detail.isBlank()) "" else " $detail"
        Log.d(TAG, line)
        PoojaAssistantState.lastRecognizerEvent = if (detail.isBlank()) event else "$event ($detail)"
    }

    private fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS"
        SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "ERROR_LANGUAGE_NOT_SUPPORTED"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "ERROR_LANGUAGE_UNAVAILABLE"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "ERROR_TOO_MANY_REQUESTS"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "ERROR_SERVER_DISCONNECTED"
        else -> "ERROR_$error"
    }

    /** True only while a real SpeechRecognizer session is running (startListening succeeded). */
    private fun setRecognitionActive(activeNow: Boolean) {
        if (PoojaAssistantState.recognitionActive != activeNow) {
            PoojaAssistantState.recognitionActive = activeNow
            updateNotification()
        }
    }

    private fun updateMode(newMode: AssistantMode, status: String) {
        if (mode != newMode) {
            Log.d(TAG, "mode ${mode} -> $newMode")
        }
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

    private fun removeRunnable(r: Runnable?) {
        if (r != null) mainHandler.removeCallbacks(r)
    }

    private fun clearTimeout() {
        removeRunnable(timeoutRunnable)
        timeoutRunnable = null
        removeRunnable(endOfSpeechRunnable)
        endOfSpeechRunnable = null
    }

    /** Cancels only our scheduled recognizer start/restart/timeout work (never unrelated callbacks). */
    private fun cancelScheduledRecognition() {
        startToken++
        restartToken++
        removeRunnable(scheduledStartRunnable)
        scheduledStartRunnable = null
        removeRunnable(scheduledRestartRunnable)
        scheduledRestartRunnable = null
        clearTimeout()
    }

    private fun cancelActiveRecognizerForTransition(reason: String) {
        setRecognitionActive(false)
        suppressCallbacks = true
        try { recognizer?.cancel() } catch (e: Exception) {}
        logRecognition("cancel", "reason=$reason")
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
            Log.d(TAG, "recognizer created info=${PoojaAssistantState.recognizerInfo}")
        } catch (e: Exception) {
            recognizer = null
            usingOnDevice = false
            Log.e(TAG, "recognizer create failed: ${e.javaClass.simpleName}: ${e.localizedMessage}")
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
        logRecognition("recognizer_destroyed")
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
            Log.d(TAG, "recreated standard SpeechRecognizer after on-device failure")
        } catch (e: Exception) {
            recognizer = null
            Log.e(TAG, "standard recognizer recreate failed: ${e.localizedMessage}")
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

    /**
     * Starts exactly one finite recognition session after a short cancel-settle
     * delay. All older pending starts/restarts/timeouts are invalidated by tokens,
     * so stale callbacks cannot spawn duplicate SpeechRecognizer sessions.
     */
    private fun beginRecognition(targetMode: AssistantMode, followUp: Boolean = false) {
        if (!active || paused || destroyed) {
            logRecognition("begin_ignored", "target=$targetMode")
            return
        }
        if (!AssistantLauncher.hasMicPermission(this)) {
            recordError("RECORD_AUDIO permission missing")
            updateMode(AssistantMode.ERROR, "Microphone permission नहीं है।")
            return
        }
        cancelScheduledRecognition()
        followUpListening = followUp
        setRecognitionActive(false)
        suppressCallbacks = true
        recognizerBusyCount = 0
        try { recognizer?.cancel() } catch (e: Exception) {}
        val token = startToken
        logRecognition("begin_scheduled", "target=$targetMode followUp=$followUp")
        val runnable = Runnable {
            if (token != startToken) {
                Log.d(TAG, "recognition[start_ignored] stale token=$token current=$startToken")
                return@Runnable
            }
            scheduledStartRunnable = null
            if (!active || paused || destroyed || mode != targetMode) {
                logRecognition("start_aborted", "target=$targetMode current=$mode")
                return@Runnable
            }
            ensureRecognizer()
            val rec = recognizer
            if (rec == null) {
                recordError("SpeechRecognizer unavailable")
                scheduleRecognitionRestart(targetMode, 1200, followUp)
                return@Runnable
            }
            lastPartial = ""
            recognizerToken++
            suppressCallbacks = false
            try {
                rec.startListening(buildRecognizerIntent(targetMode == AssistantMode.WAKE_WORD, followUp))
                // Only a successful startListening() means recognition is truly active.
                setRecognitionActive(true)
                recognizerBusyCount = 0
                Log.d(TAG, "recognition[started] session=$recognizerToken target=$targetMode followUp=$followUp onDevice=$usingOnDevice")
                PoojaAssistantState.lastRecognizerEvent = "listening_started"
                scheduleListenTimeout(targetMode, followUp, token, recognizerToken)
            } catch (e: Exception) {
                suppressCallbacks = false
                setRecognitionActive(false)
                Log.e(TAG, "recognition[start_failed] ${e.javaClass.simpleName}: ${e.localizedMessage}")
                recordError("startListening failed: ${e.localizedMessage ?: e.javaClass.simpleName}")
                if (targetMode == AssistantMode.WAKE_WORD || targetMode == AssistantMode.LISTENING) {
                    scheduleRecognitionRestart(targetMode, 800, followUp)
                }
            }
        }
        scheduledStartRunnable = runnable
        mainHandler.postDelayed(runnable, 220)
    }

    private fun scheduleListenTimeout(
        targetMode: AssistantMode,
        followUp: Boolean,
        startTokenAtStart: Int,
        sessionAtStart: Long
    ) {
        clearTimeout()
        val timeoutMs = when {
            targetMode == AssistantMode.WAKE_WORD -> 15000L
            followUp -> 9000L
            else -> 13000L
        }
        val runnable = Runnable {
            if (startTokenAtStart != startToken || sessionAtStart != recognizerToken) return@Runnable
            if (!active || paused || destroyed || mode != targetMode) return@Runnable
            timeoutRunnable = null
            if (targetMode == AssistantMode.LISTENING && lastPartial.isNotBlank()) {
                val partial = lastPartial
                lastPartial = ""
                suppressCallbacks = true
                setRecognitionActive(false)
                try { recognizer?.cancel() } catch (e: Exception) {}
                logRecognition("timeout_finalize_partial", "session=$sessionAtStart")
                handleFinalTranscript(partial)
            } else {
                setRecognitionActive(false)
                suppressCallbacks = true
                try { recognizer?.cancel() } catch (e: Exception) {}
                logRecognition("listen_timeout", "session=$sessionAtStart target=$targetMode")
                PoojaAssistantState.lastRecognizerEvent = "listen_timeout"
                onRecognitionProblem(targetMode, lookForWake = targetMode == AssistantMode.WAKE_WORD)
            }
        }
        timeoutRunnable = runnable
        mainHandler.postDelayed(runnable, timeoutMs)
    }

    private fun scheduleEndOfSpeechRecovery(targetMode: AssistantMode, sessionAtStart: Long) {
        removeRunnable(endOfSpeechRunnable)
        val runnable = Runnable {
            if (sessionAtStart != recognizerToken) return@Runnable
            if (!active || paused || destroyed || mode != targetMode) return@Runnable
            endOfSpeechRunnable = null
            if (PoojaAssistantState.recognitionActive) {
                setRecognitionActive(false)
                suppressCallbacks = true
                try { recognizer?.cancel() } catch (e: Exception) {}
                if (targetMode == AssistantMode.LISTENING && lastPartial.isNotBlank()) {
                    val partial = lastPartial
                    lastPartial = ""
                    logRecognition("end_of_speech_finalize_partial", "session=$sessionAtStart")
                    PoojaAssistantState.lastRecognizerEvent = "end_of_speech_partial"
                    handleFinalTranscript(partial)
                } else {
                    logRecognition("end_of_speech_no_result", "session=$sessionAtStart target=$targetMode")
                    PoojaAssistantState.lastRecognizerEvent = "end_of_speech_no_result"
                    onRecognitionProblem(targetMode, lookForWake = targetMode == AssistantMode.WAKE_WORD)
                }
            }
        }
        endOfSpeechRunnable = runnable
        mainHandler.postDelayed(runnable, 3500L)
    }

    /** Schedules (or replaces) exactly one restart of recognition in [targetMode]. */
    private fun scheduleRecognitionRestart(
        targetMode: AssistantMode,
        delayMs: Long,
        followUpOverride: Boolean? = null
    ) {
        if (!active || paused || destroyed) return
        cancelScheduledRecognition()
        suppressCallbacks = true
        setRecognitionActive(false)
        try { recognizer?.cancel() } catch (e: Exception) {}
        val followUp = followUpOverride ?: followUpListening
        val token = restartToken
        logRecognition("restart_scheduled", "target=$targetMode delay=${delayMs}ms followUp=$followUp")
        val runnable = Runnable {
            if (token != restartToken) {
                Log.d(TAG, "recognition[restart_ignored] stale token=$token current=$restartToken")
                return@Runnable
            }
            scheduledRestartRunnable = null
            if (!active || paused || destroyed) return@Runnable
            logRecognition("restart_firing", "target=$targetMode")
            if (targetMode == AssistantMode.WAKE_WORD) {
                if (settings.isWakeWordEnabled()) {
                    PoojaAssistantState.recognizerRestartCount += 1
                    updateMode(AssistantMode.WAKE_WORD, "Wake Word का इंतज़ार: \"Hey DREAM\" / \"सुनो ड्रीम\"")
                    beginRecognition(AssistantMode.WAKE_WORD)
                } else {
                    standby()
                }
            } else {
                PoojaAssistantState.recognizerRestartCount += 1
                updateMode(
                    AssistantMode.LISTENING,
                    if (followUp) "और कुछ? बोलिए, मैं सुन रही हूँ..." else "सुन रही हूँ..."
                )
                beginRecognition(AssistantMode.LISTENING, followUp = followUp)
            }
        }
        scheduledRestartRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs.coerceAtLeast(50L))
    }

    private fun onRecognitionProblem(targetMode: AssistantMode, lookForWake: Boolean) {
        if (!active || paused || destroyed) return
        setRecognitionActive(false)
        suppressCallbacks = true
        logRecognition("problem", "target=$targetMode lookForWake=$lookForWake partial=${lastPartial.isNotBlank()}")
        val action = VoiceRuntimePolicy.problemAction(
            targetWakeWord = targetMode == AssistantMode.WAKE_WORD,
            hasPartial = lastPartial.isNotBlank(),
            hasPendingConfirmation = expectingConfirmation && pendingAction != null,
            hasPendingChoice = processor.hasPendingChoice(),
            continuousConversation = settings.isContinuousConversation(),
            followUp = followUpListening,
            wakeWordEnabled = settings.isWakeWordEnabled()
        )
        when (action) {
            VoiceRuntimePolicy.ProblemAction.FINALIZE_PARTIAL -> {
                val partial = lastPartial
                lastPartial = ""
                logRecognition("problem_finalize_partial", "chars=${partial.length}")
                handleFinalTranscript(partial)
            }
            VoiceRuntimePolicy.ProblemAction.RESTART_WAKE -> {
                PoojaAssistantState.lastRecognizerEvent = if (targetMode == AssistantMode.WAKE_WORD) "wake_problem" else "followup_problem"
                scheduleRecognitionRestart(AssistantMode.WAKE_WORD, if (PoojaAssistantState.online) 700L else 2500L)
            }
            VoiceRuntimePolicy.ProblemAction.RESTART_LISTEN -> {
                // Continuous conversation / confirmation / pending choice must
                // survive silence, no-match and timeouts without an apology.
                val delay = if (PoojaAssistantState.online) 450L else 2500L
                PoojaAssistantState.lastRecognizerEvent = when {
                    expectingConfirmation && pendingAction != null -> "confirm_listen_restart"
                    processor.hasPendingChoice() -> "choice_listen_restart"
                    else -> "continuous_listen_restart"
                }
                scheduleRecognitionRestart(AssistantMode.LISTENING, delay, followUpOverride = true)
            }
            VoiceRuntimePolicy.ProblemAction.STANDBY -> standby()
            VoiceRuntimePolicy.ProblemAction.APOLOGIZE_WAKE -> finishReply(
                "मुझे कुछ सुनाई नहीं दिया। \"Hey DREAM\" या \"सुनो ड्रीम\" बोलकर फिर बोलिए।",
                "Speech Recognition",
                nextOverride = NextAction.WAKE
            )
        }
    }

    private fun handleRecognizerError(error: Int) {
        if (!active || paused || destroyed) return
        setRecognitionActive(false)
        suppressCallbacks = true
        clearTimeout()
        val currentMode = mode
        val name = errorName(error)
        Log.w(TAG, "recognition[error] $name ($error) mode=$currentMode session=$recognizerToken")
        PoojaAssistantState.lastRecognizerEvent = "error_$name"
        if (currentMode != AssistantMode.WAKE_WORD && currentMode != AssistantMode.LISTENING) {
            // Late error from a recognizer session we already cancelled during TTS/thinking.
            logRecognition("error_ignored", "mode=$currentMode error=$name")
            return
        }
        val targetMode = if (currentMode == AssistantMode.WAKE_WORD) AssistantMode.WAKE_WORD else AssistantMode.LISTENING

        if (usingOnDevice && !onDeviceFallbackTried && VoiceRuntimePolicy.shouldFallbackFromOnDevice(error)) {
            Log.w(TAG, "on-device recognizer error $name — falling back to standard recognizer")
            PoojaAssistantState.lastRecognizerEvent = "on_device_fallback_$name"
            recreateStandardRecognizer()
            scheduleRecognitionRestart(targetMode, 350)
            return
        }

        when {
            VoiceRuntimePolicy.isSilenceError(error) -> {
                // Normal finite-session end conditions; recover without permanent failure.
                onRecognitionProblem(targetMode, lookForWake = targetMode == AssistantMode.WAKE_WORD)
                return
            }
            VoiceRuntimePolicy.isBusyError(error) || VoiceRuntimePolicy.isAudioOrClientError(error) -> {
                recognizerBusyCount += 1
                recordError("Recognizer $name (${recognizerBusyCount})")
                if (VoiceRuntimePolicy.shouldRecreateRecognizer(error, recognizerBusyCount)) {
                    if (usingOnDevice && !onDeviceFallbackTried) recreateStandardRecognizer() else destroyRecognizer()
                    recognizerBusyCount = 0
                }
                scheduleRecognitionRestart(
                    targetMode,
                    VoiceRuntimePolicy.errorRetryDelayMs(error, PoojaAssistantState.online)
                )
                return
            }
            VoiceRuntimePolicy.isNetworkError(error) -> {
                PoojaAssistantState.online = processor.isOnline()
                if (!PoojaAssistantState.online) {
                    recordError("Offline: network speech recognition unavailable ($name)")
                    updateMode(
                        AssistantMode.ERROR,
                        "Offline Speech Recognition उपलब्ध नहीं। फोन की Settings में Google Hindi offline speech model install करें, या इंटरनेट का इंतज़ार करें। (Auto-retry चालू है)"
                    )
                } else {
                    recordError("Speech recognition network/server error ($name)")
                }
                scheduleRecognitionRestart(
                    targetMode,
                    VoiceRuntimePolicy.errorRetryDelayMs(error, PoojaAssistantState.online)
                )
                return
            }
            VoiceRuntimePolicy.isPermissionError(error) -> {
                recordError("SpeechRecognizer permission denied")
                updateMode(AssistantMode.ERROR, "Microphone permission नहीं है।")
                return
            }
            VoiceRuntimePolicy.isLanguageError(error) -> {
                recordError("Recognizer language unavailable ($name)")
                updateMode(
                    AssistantMode.ERROR,
                    "हिंदी Speech Recognition इस डिवाइस पर उपलब्ध नहीं है। Google Speech / offline Hindi model जाँचें।"
                )
                return
            }
            else -> {
                recordError("Recognizer error $name")
                scheduleRecognitionRestart(
                    targetMode,
                    VoiceRuntimePolicy.errorRetryDelayMs(error, PoojaAssistantState.online)
                )
                return
            }
        }
    }

    // ===================== RecognitionListener =====================

    override fun onReadyForSpeech(params: Bundle?) {
        if (suppressCallbacks) return
        logRecognition("ready_for_speech", "session=$recognizerToken")
    }

    override fun onBeginningOfSpeech() {
        if (suppressCallbacks) return
        logRecognition("beginning_of_speech", "session=$recognizerToken")
        PoojaAssistantState.lastRecognizerEvent = "speech_detected"
    }

    override fun onRmsChanged(rmsdB: Float) {}

    override fun onBufferReceived(buffer: ByteArray?) {}

    override fun onEndOfSpeech() {
        if (suppressCallbacks) return
        logRecognition("end_of_speech", "session=$recognizerToken mode=$mode")
        PoojaAssistantState.lastRecognizerEvent = "end_of_speech"
        if (mode == AssistantMode.WAKE_WORD || mode == AssistantMode.LISTENING) {
            // Results normally follow immediately; if the recognizer stalls, recover
            // into a fresh finite session (never leave the microphone logically dead).
            scheduleEndOfSpeechRecovery(mode, recognizerToken)
        }
    }

    override fun onError(error: Int) {
        if (suppressCallbacks) {
            Log.d(TAG, "recognition[stale_error_ignored] ${errorName(error)}")
            return
        }
        clearTimeout()
        setRecognitionActive(false)
        handleRecognizerError(error)
    }

    override fun onResults(results: Bundle?) {
        if (suppressCallbacks) {
            Log.d(TAG, "recognition[stale_results_ignored] session=$recognizerToken")
            return
        }
        clearTimeout()
        setRecognitionActive(false)
        val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        logRecognition("results", "session=$recognizerToken count=${texts.size} mode=$mode")
        if (mode == AssistantMode.WAKE_WORD) {
            val (detected, remainder) = detectWakeWord(texts)
            if (detected) {
                PoojaAssistantState.lastRecognizerEvent = "wake_detected"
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
                PoojaAssistantState.lastRecognizerEvent = "empty_result"
                onRecognitionProblem(AssistantMode.LISTENING, false)
            } else {
                PoojaAssistantState.lastRecognizerEvent = "transcript_received"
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
        if (partial != lastPartial) {
            logRecognition("partial", "chars=${partial.length} session=$recognizerToken")
        }
        lastPartial = partial
        PoojaAssistantState.userText = partial
        PoojaAssistantState.lastRecognizerEvent = "partial_result"
        // Reset timeout as the user is still speaking; cancel any end-of-speech guard.
        clearTimeout()
        val timeoutMs = if (followUpListening) 9000L else 13000L
        val targetMode = mode
        val token = startToken
        val session = recognizerToken
        val runnable = Runnable {
            if (token != startToken || session != recognizerToken) return@Runnable
            if (!active || paused || destroyed || mode != targetMode) return@Runnable
            timeoutRunnable = null
            if (lastPartial.isNotBlank()) {
                val text = lastPartial
                lastPartial = ""
                suppressCallbacks = true
                setRecognitionActive(false)
                try { recognizer?.cancel() } catch (e: Exception) {}
                logRecognition("partial_timeout_finalize", "session=$session")
                handleFinalTranscript(text)
            } else {
                setRecognitionActive(false)
                suppressCallbacks = true
                try { recognizer?.cancel() } catch (e: Exception) {}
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
        logRecognition("start_wake")
        cancelSpeechAndBargeIn()
        PoojaAssistantState.pendingPrompt = pendingAction?.let { PoojaAssistantState.pendingPrompt }
        updateMode(AssistantMode.WAKE_WORD, "Wake Word का इंतज़ार: \"Hey DREAM\" / \"सुनो ड्रीम\"")
        beginRecognition(AssistantMode.WAKE_WORD)
    }

    private fun standby() {
        logRecognition("standby")
        cancelScheduledRecognition()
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
        logRecognition("start_command_listening", "followUp=$followUp")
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
        cancelScheduledRecognition()
        setRecognitionActive(false)
        speakingToken++
        try { bargeIn.stop() } catch (e: Exception) {}
        // Stop real TTS playback too so a Listen press / standby / wake switch
        // during speech cannot leave audio and lip-sync running.
        try { voice.stop() } catch (e: Exception) {}
        // Abort any in-flight on-device llama.cpp generation on interrupt.
        if (::localAiManager.isInitialized) {
            try { localAiManager.cancel() } catch (e: Exception) {}
        }
    }

    private fun handleBargeIn() {
        if (!active || paused || destroyed || mode != AssistantMode.SPEAKING) return
        Log.d(TAG, "recognition[barge_in] user speech detected during TTS")
        PoojaAssistantState.lastRecognizerEvent = "barge_in"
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
        cancelScheduledRecognition()
        suppressCallbacks = true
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

    private fun shouldUseLocalRouterOffline(): Boolean {
        val provider = settings.getProvider()
        if (settings.isLocalAiOnly() || provider == AiProvider.LOCAL) return true
        if (provider == AiProvider.AUTO && settings.isPreferLocalAi()) {
            return try {
                localAiManager.status().ready
            } catch (e: Exception) {
                false
            }
        }
        return false
    }

    private fun processUserText(text: String) {
        cancelScheduledRecognition()
        suppressCallbacks = true
        Log.d(TAG, "processing user transcript chars=${text.length}")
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
                        if (!PoojaAssistantState.online && !shouldUseLocalRouterOffline()) {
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
        cancelScheduledRecognition()
        cancelSpeechAndBargeIn()
        suppressCallbacks = true
        try { recognizer?.cancel() } catch (e: Exception) {}

        if (!settings.isVoiceOutputEnabled()) {
            Log.d(TAG, "TTS disabled — continuing after 450ms")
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
                            ttsFailed = false
                            // TTS failure must not strand the continuous mic loop.
                            // The honest error remains in PoojaAssistantState.lastError
                            // while listening resumes after a short recovery delay.
                            Log.w(TAG, "TTS failed — continuing conversation flow next=$next")
                            mainHandler.postDelayed({
                                if (token == speakingToken && active && !paused && !destroyed) {
                                    handleNextAction(next)
                                }
                            }, 900)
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
        Log.d(TAG, "next action=$next mode=$mode continuous=${settings.isContinuousConversation()}")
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
        cancelScheduledRecognition()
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
        cancelScheduledRecognition()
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
        cancelScheduledRecognition()
        if (!active || paused || destroyed) return
        cancelSpeechAndBargeIn()
        suppressCallbacks = true
        try { recognizer?.cancel() } catch (e: Exception) {}
        if (settings.isWakeWordEnabled()) startWakeListening() else standby()
    }

    private fun pauseAssistant() {
        Log.d(TAG, "recognition[pause] explicit user pause")
        paused = true
        PoojaAssistantState.isPaused = true
        cancelScheduledRecognition()
        setRecognitionActive(false)
        pendingAction = null
        expectingConfirmation = false
        PoojaAssistantState.pendingPrompt = null
        speakingToken++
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
        Log.d(TAG, "recognition[resume] explicit user resume")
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
        Log.d(TAG, "recognition[shutdown] explicit user stop")
        active = false
        paused = false
        speakingToken++
        cancelScheduledRecognition()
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
