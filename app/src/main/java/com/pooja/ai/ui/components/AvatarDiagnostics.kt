package com.pooja.ai.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Snapshot decoded from `window.PoojaAvatar.debugInfo()` + a live bridge probe.
 * Every value here comes from the real WebView/JS runtime; defaults are used
 * only when the probe could not read the live page.
 */
data class AvatarDebugSnapshot(
    val apiPresent: Boolean = false,
    val bridgePresent: Boolean = false,
    val webgl: Boolean = false,
    val webgl2: Boolean = false,
    val webglVersion: String = "",
    val glbLoaded: Boolean = false,
    val ready: Boolean = false,
    val failed: Boolean = false,
    val paused: Boolean = false,
    val morphTargetsDetected: Boolean = false,
    val morphMeshCount: Int = 0,
    val morphCount: Int = 0,
    val jointCount: Int = 0,
    val talking: Boolean = false,
    val speechActive: Boolean = false,
    val speechRealAudio: Boolean = false,
    val speechAudioMode: String = "",
    val speechAmplitude: Float = 0f,
    val mouthWeight: Float = 0f,
    val fps: Float = 0f,
    val version: String = "",
    val lastError: String = "",
    val probeError: String = ""
)

/**
 * Process-wide, observable snapshot of the real 3D avatar WebView runtime for
 * the internal Diagnostics screen. Updated only from real WebView callbacks
 * and live JS probes; never fabricated.
 */
object AvatarDiagnosticsState {
    private val instanceCounter = AtomicInteger(0)

    private var currentInstance = 0

    var mounted by mutableStateOf(false)
        private set
    var hasSnapshot by mutableStateOf(false)
        private set
    var webViewUrl by mutableStateOf("")
        private set
    var pageStarted by mutableStateOf(false)
        private set
    var pageLoaded by mutableStateOf(false)
        private set
    var webGlInitialized by mutableStateOf(false)
        private set
    var webGlVersion by mutableStateOf("")
        private set
    var glbLoaded by mutableStateOf(false)
        private set
    var avatarReady by mutableStateOf(false)
        private set
    var morphTargetsDetected by mutableStateOf(false)
        private set
    var morphTargetCount by mutableStateOf(0)
        private set
    var morphMeshCount by mutableStateOf(0)
        private set
    var jointCount by mutableStateOf(0)
        private set
    var jsBridgeConnected by mutableStateOf(false)
        private set
    var jsApiPresent by mutableStateOf(false)
        private set
    var bridgeVersion by mutableStateOf("")
        private set
    var jsFailed by mutableStateOf(false)
        private set
    var jsTalking by mutableStateOf(false)
        private set
    var jsMouthWeight by mutableStateOf(0f)
        private set
    var jsSpeechAudioMode by mutableStateOf("")
        private set
    var jsSpeechAmplitude by mutableStateOf(0f)
        private set
    var jsFps by mutableStateOf(0f)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set
    var lastConsoleError by mutableStateOf<String?>(null)
        private set
    var lastPerf by mutableStateOf("")
        private set
    var lastProbeAt by mutableStateOf(0L)
        private set

    fun nextInstanceId(): Int = instanceCounter.incrementAndGet()

    /** Called when a new WebView instance mounts: clear the old snapshot first. */
    fun startInstance(id: Int, url: String) {
        currentInstance = id
        mounted = true
        hasSnapshot = true
        webViewUrl = url
        pageStarted = false
        pageLoaded = false
        webGlInitialized = false
        webGlVersion = ""
        glbLoaded = false
        avatarReady = false
        morphTargetsDetected = false
        morphTargetCount = 0
        morphMeshCount = 0
        jointCount = 0
        jsBridgeConnected = false
        jsApiPresent = false
        bridgeVersion = ""
        jsFailed = false
        jsTalking = false
        jsMouthWeight = 0f
        jsSpeechAudioMode = ""
        jsSpeechAmplitude = 0f
        jsFps = 0f
        lastError = null
        lastConsoleError = null
        lastPerf = ""
        lastProbeAt = 0L
    }

    /** Called when the WebView instance is disposed; ignores stale instances. */
    fun stopInstance(id: Int) {
        if (id != currentInstance) return
        mounted = false
        pageStarted = false
        pageLoaded = false
        webGlInitialized = false
        glbLoaded = false
        avatarReady = false
        morphTargetsDetected = false
        jsBridgeConnected = false
        jsApiPresent = false
        jsTalking = false
        jsMouthWeight = 0f
    }

    fun onPageStarted(id: Int, url: String) {
        if (id != currentInstance) return
        pageStarted = true
        pageLoaded = false
        webViewUrl = url
    }

    fun onPageLoaded(id: Int, url: String) {
        if (id != currentInstance) return
        pageStarted = false
        pageLoaded = true
        webViewUrl = url
    }

    /** Any callback through @JavascriptInterface proves the JS->Kotlin bridge works. */
    fun onNativeCallback(id: Int) {
        if (id != currentInstance) return
        jsBridgeConnected = true
    }

    fun onAvatarError(id: Int, message: String) {
        if (id != currentInstance) return
        jsFailed = true
        webGlInitialized = false
        avatarReady = false
        jsTalking = false
        jsMouthWeight = 0f
        lastError = message.ifBlank { "avatar error" }
    }

    fun onPerf(id: Int, info: String) {
        if (id != currentInstance) return
        jsBridgeConnected = true
        lastPerf = info
    }

    fun onConsoleError(id: Int, message: String) {
        if (id != currentInstance) return
        lastConsoleError = message
    }

    fun applySnapshot(id: Int, snapshot: AvatarDebugSnapshot) {
        if (id != currentInstance) return
        hasSnapshot = true
        lastProbeAt = System.currentTimeMillis()
        jsApiPresent = snapshot.apiPresent
        jsBridgeConnected = jsBridgeConnected || snapshot.bridgePresent
        if (!snapshot.apiPresent) {
            jsFailed = true
            webGlInitialized = false
            glbLoaded = false
            avatarReady = false
            morphTargetsDetected = false
            jsTalking = false
            jsMouthWeight = 0f
            if (snapshot.probeError.isNotBlank()) lastError = snapshot.probeError
            return
        }
        webGlInitialized = snapshot.webgl
        webGlVersion = snapshot.webglVersion
        glbLoaded = snapshot.glbLoaded
        avatarReady = snapshot.ready
        morphTargetsDetected = snapshot.morphTargetsDetected
        morphTargetCount = snapshot.morphCount
        morphMeshCount = snapshot.morphMeshCount
        jointCount = snapshot.jointCount
        jsTalking = snapshot.talking
        jsMouthWeight = snapshot.mouthWeight
        jsSpeechAudioMode = snapshot.speechAudioMode
        jsSpeechAmplitude = snapshot.speechAmplitude
        jsFps = snapshot.fps
        jsFailed = snapshot.failed
        if (snapshot.version.isNotBlank()) bridgeVersion = snapshot.version
        if (snapshot.lastError.isNotBlank()) lastError = snapshot.lastError
        if (snapshot.ready) jsBridgeConnected = true
    }

    fun clearErrors() {
        lastError = null
        lastConsoleError = null
    }
}

/** Decodes the JSON-encoded string returned by WebView.evaluateJavascript(). */
internal fun decodeJsEvaluationString(raw: String?): String? {
    val trimmed = raw?.trim() ?: return null
    if (trimmed.isEmpty() || trimmed == "null" || trimmed == "undefined") return null
    if (trimmed.startsWith("\"")) {
        return try {
            val wrapper = JSONObject("{\"v\":$trimmed}")
            if (wrapper.has("v") && !wrapper.isNull("v")) wrapper.getString("v") else null
        } catch (e: Exception) {
            null
        }
    }
    return trimmed
}

/** Parses a live `PoojaAvatar.debugInfo()` probe result into a snapshot. */
internal fun parseAvatarProbe(raw: String?): AvatarDebugSnapshot? {
    val text = decodeJsEvaluationString(raw) ?: return null
    val obj = try {
        JSONObject(text)
    } catch (e: Exception) {
        return null
    }
    val api = obj.optBoolean("api", false)
    val bridge = obj.optBoolean("bridge", false)
    if (!api) {
        return AvatarDebugSnapshot(
            apiPresent = false,
            bridgePresent = bridge,
            probeError = obj.optString("error", "")
        )
    }
    val anim = obj.optJSONObject("anim")
    return AvatarDebugSnapshot(
        apiPresent = true,
        bridgePresent = bridge,
        webgl = obj.optBoolean("webgl", false),
        webgl2 = obj.optBoolean("webgl2", false),
        webglVersion = obj.optString("webglVersion", ""),
        glbLoaded = obj.optBoolean("glbLoaded", false),
        ready = obj.optBoolean("ready", false),
        failed = obj.optBoolean("failed", false),
        paused = obj.optBoolean("paused", false),
        morphTargetsDetected = obj.optBoolean("morphTargetsDetected", false),
        morphMeshCount = obj.optInt("morphMeshes", 0),
        morphCount = obj.optInt("shapes", 0),
        jointCount = obj.optInt("joints", 0),
        talking = obj.optBoolean("talking", false),
        speechActive = obj.optBoolean("speechActive", false),
        speechRealAudio = obj.optBoolean("speechRealAudio", false),
        speechAudioMode = obj.optString("speechAudioMode", ""),
        speechAmplitude = obj.optDouble("speechAmplitude", 0.0).toFloat(),
        mouthWeight = anim?.optDouble("mouthWeight", 0.0)?.toFloat() ?: 0f,
        fps = obj.optDouble("fps", 0.0).toFloat(),
        version = obj.optString("version", ""),
        lastError = obj.optString("lastError", "")
    )
}

enum class DiagnosticStatus { PASS, FAIL, UNKNOWN }

data class DiagnosticItem(
    val key: String,
    val label: String,
    val value: String,
    val status: DiagnosticStatus,
    val detail: String
)

data class DiagnosticsInput(
    val serviceActive: Boolean = false,
    val paused: Boolean = false,
    val mode: String = "OFF",
    val recognitionActive: Boolean = false,
    val continuousSetting: Boolean = false,
    val recognizerInfo: String = "",
    val recognizerEvent: String = "idle",
    val restartCount: Int = 0,
    val ttsActive: Boolean = false,
    val ttsAudioMode: String = "idle",
    val ttsAmplitude: Float = 0f,
    val voiceOutputEnabled: Boolean = true,
    val avatarVoiceSyncEnabled: Boolean = true,
    val avatarMounted: Boolean = false,
    val avatarHasSnapshot: Boolean = false,
    val webViewUrl: String = "",
    val pageLoaded: Boolean = false,
    val webGlInitialized: Boolean = false,
    val webGlVersion: String = "",
    val glbLoaded: Boolean = false,
    val avatarReady: Boolean = false,
    val morphTargetsDetected: Boolean = false,
    val morphTargetCount: Int = 0,
    val morphMeshCount: Int = 0,
    val jointCount: Int = 0,
    val jsBridgeConnected: Boolean = false,
    val avatarVersion: String = "",
    val jsFailed: Boolean = false,
    val jsTalking: Boolean = false,
    val jsMouthWeight: Float = 0f,
    val jsSpeechAudioMode: String = "",
    val jsSpeechAmplitude: Float = 0f,
    val jsFps: Float = 0f,
    val avatarError: String? = null
)

/**
 * Pure derivation of the Diagnostics screen rows. All values reflect real
 * runtime state; UNKNOWN is shown when a component has not reported yet (never
 * treated as PASS).
 */
fun buildDiagnosticItems(input: DiagnosticsInput): List<DiagnosticItem> {
    val avatarError = !input.avatarError.isNullOrBlank() || input.jsFailed
    val liveAvatar = input.avatarMounted && input.avatarHasSnapshot
    fun avatarStatus(pass: Boolean, failed: Boolean): DiagnosticStatus = when {
        pass -> DiagnosticStatus.PASS
        failed -> DiagnosticStatus.FAIL
        else -> DiagnosticStatus.UNKNOWN
    }

    val webViewLoaded = input.pageLoaded
    val webViewFailed = avatarError && !webViewLoaded
    val webViewStatus = when {
        webViewLoaded -> DiagnosticStatus.PASS
        webViewFailed -> DiagnosticStatus.FAIL
        else -> DiagnosticStatus.UNKNOWN
    }

    val webGlLoaded = liveAvatar && input.webGlInitialized
    val webGlFailed = avatarError || (input.pageLoaded && !input.webGlInitialized)
    val webGlStatus = avatarStatus(webGlLoaded, webGlFailed)

    val glbOk = liveAvatar && input.glbLoaded
    val glbFailed = avatarError || (input.pageLoaded && !input.glbLoaded && input.jsFailed)
    val glbStatus = avatarStatus(glbOk, glbFailed)

    val readyOk = liveAvatar && input.avatarReady
    val readyFailed = avatarError || (input.pageLoaded && input.avatarReady.not() && input.jsFailed)
    val readyStatus = avatarStatus(readyOk, readyFailed)

    val morphOk = liveAvatar && input.morphTargetsDetected
    val morphFailed = (liveAvatar && input.avatarReady && !input.morphTargetsDetected) || avatarError
    val morphStatus = avatarStatus(morphOk, morphFailed)

    val bridgeOk = liveAvatar && input.jsBridgeConnected
    val bridgeFailed = avatarError || (input.pageLoaded && !input.jsBridgeConnected)
    val bridgeStatus = avatarStatus(bridgeOk, bridgeFailed)

    val recognizerStatus = when {
        input.recognitionActive -> DiagnosticStatus.PASS
        !input.serviceActive -> DiagnosticStatus.UNKNOWN
        input.paused -> DiagnosticStatus.UNKNOWN
        else -> DiagnosticStatus.FAIL
    }
    val continuousActive = input.continuousSetting && input.serviceActive && !input.paused
    val continuousStatus = when {
        continuousActive -> DiagnosticStatus.PASS
        !input.continuousSetting -> DiagnosticStatus.UNKNOWN
        !input.serviceActive -> DiagnosticStatus.FAIL
        else -> DiagnosticStatus.FAIL
    }

    val lipSyncActive = input.ttsActive && input.avatarReady && input.avatarVoiceSyncEnabled &&
        input.jsTalking && input.avatarMounted
    val lipSyncStatus = when {
        lipSyncActive -> DiagnosticStatus.PASS
        !input.ttsActive -> DiagnosticStatus.UNKNOWN
        !input.avatarVoiceSyncEnabled -> DiagnosticStatus.UNKNOWN
        else -> DiagnosticStatus.FAIL
    }

    return listOf(
        DiagnosticItem(
            key = "webview_loaded",
            label = "WebView loaded",
            value = if (webViewLoaded) "YES" else "NO",
            status = webViewStatus,
            detail = if (input.webViewUrl.isBlank()) "asset URL not started" else input.webViewUrl
        ),
        DiagnosticItem(
            key = "webgl_initialized",
            label = "WebGL initialized",
            value = if (webGlLoaded) "YES" else "NO",
            status = webGlStatus,
            detail = if (input.webGlVersion.isBlank()) "no WebGL context reported" else input.webGlVersion
        ),
        DiagnosticItem(
            key = "glb_loaded",
            label = "GLB loaded",
            value = if (glbOk) "YES" else "NO",
            status = glbStatus,
            detail = if (glbOk) "pooja_avatar.glb parsed by GLTFLoader" else "model not loaded"
        ),
        DiagnosticItem(
            key = "avatar_ready",
            label = "Avatar ready",
            value = if (readyOk) "YES" else "NO",
            status = readyStatus,
            detail = if (input.avatarVersion.isBlank()) "renderer did not report ready" else "renderer v${input.avatarVersion}"
        ),
        DiagnosticItem(
            key = "morph_targets",
            label = "Morph targets detected",
            value = if (morphOk) "YES" else "NO",
            status = morphStatus,
            detail = "shapes=${input.morphTargetCount}, morphMeshes=${input.morphMeshCount}, joints=${input.jointCount}"
        ),
        DiagnosticItem(
            key = "js_bridge",
            label = "JS bridge connected",
            value = if (bridgeOk) "YES" else "NO",
            status = bridgeStatus,
            detail = if (input.jsBridgeConnected) "window.PoojaNative callbacks verified" else "no native callback/probe yet"
        ),
        DiagnosticItem(
            key = "speech_recognizer",
            label = "SpeechRecognizer active",
            value = if (input.recognitionActive) "YES" else "NO",
            status = recognizerStatus,
            detail = "mode=${input.mode}, event=${input.recognizerEvent}, restarts=${input.restartCount}" +
                if (input.recognizerInfo.isBlank()) "" else ", engine=${input.recognizerInfo}"
        ),
        DiagnosticItem(
            key = "continuous_conversation",
            label = "Continuous conversation active",
            value = if (continuousActive) "YES" else "NO",
            status = continuousStatus,
            detail = "setting=${input.continuousSetting}, service=${input.serviceActive}, paused=${input.paused}"
        ),
        DiagnosticItem(
            key = "tts_speaking",
            label = "TTS speaking",
            value = if (input.ttsActive) "YES" else "NO",
            status = if (input.ttsActive) DiagnosticStatus.PASS else DiagnosticStatus.UNKNOWN,
            detail = "audioMode=${input.ttsAudioMode}, amplitude=${"%.3f".format(input.ttsAmplitude)}, voiceOutput=${input.voiceOutputEnabled}"
        ),
        DiagnosticItem(
            key = "avatar_lipsync",
            label = "Avatar lip-sync active",
            value = if (lipSyncActive) "YES" else "NO",
            status = lipSyncStatus,
            detail = "jsTalking=${input.jsTalking}, mouthWeight=${"%.3f".format(input.jsMouthWeight)}, " +
                "audioMode=${input.jsSpeechAudioMode.ifBlank { input.ttsAudioMode }}, " +
                "amplitude=${"%.3f".format(input.jsSpeechAmplitude)}, fps=${"%.1f".format(input.jsFps)}"
        )
    )
}
