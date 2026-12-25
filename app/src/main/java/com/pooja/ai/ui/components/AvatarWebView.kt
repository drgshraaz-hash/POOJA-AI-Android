package com.pooja.ai.ui.components

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.ValueCallback
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "PoojaAvatar"

/**
 * Live probe executed inside the WebView. It reports the actual API/bridge
 * presence and the renderer's own debugInfo JSON (WebGL, GLB, rig, morphs,
 * speech gate) for the internal Diagnostics screen.
 */
private const val AVATAR_DIAG_PROBE_JS = """(function(){
  try {
    var api = window.PoojaAvatar;
    var hasApi = !!(api && typeof api.debugInfo === 'function');
    var hasBridge = !!(window.PoojaNative && typeof window.PoojaNative.onAvatarReady === 'function');
    if (!hasApi) return JSON.stringify({ api: false, bridge: hasBridge });
    var d = JSON.parse(api.debugInfo());
    d.api = true;
    d.bridge = hasBridge;
    return JSON.stringify(d);
  } catch (e) {
    return JSON.stringify({ api: false, bridge: false, error: String(e && e.message ? e.message : e) });
  }
})()"""

internal class AvatarJsBridge(
    private val onReady: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onPerf: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onAvatarReady(info: String?) {
        val value = info ?: ""
        main.post { onReady(value) }
    }

    @JavascriptInterface
    fun onAvatarError(message: String?) {
        val value = message ?: "unknown"
        main.post { onError(value) }
    }

    @JavascriptInterface
    fun onPerf(info: String?) {
        val value = info ?: ""
        main.post { onPerf(value) }
    }
}

private class AvatarCallbacks {
    var onReady: (String) -> Unit = {}
    var onError: (String) -> Unit = {}
    var onPerf: (String) -> Unit = {}
}

private fun jsQuote(value: String): String = JSONObject.quote(value)

/**
 * Hosts the offline Three.js avatar inside a WebView.
 *
 * - Assets are served from `assets/avatar/` via [WebViewAssetLoader]; external
 *   http(s) requests are blocked.
 * - Rendering pauses on ON_PAUSE and on low-memory trims (see JS `reduceQuality`).
 * - Changing quality recreates the WebView (renderer settings are init-time).
 * - Any failure (no WebView/WebGL, load error, renderer crash, OOM) is reported
 *   through [onError] so the caller can fall back to the 2D UI.
 */
@Composable
fun AvatarWebView(
    config: AvatarWebConfig,
    runtime: AvatarRuntimeState,
    modifier: Modifier = Modifier,
    onReady: (String) -> Unit = {},
    onError: (String) -> Unit = {},
    onPerf: (String) -> Unit = {}
) {
    val callbacks = remember { AvatarCallbacks() }
    callbacks.onReady = onReady
    callbacks.onError = onError
    callbacks.onPerf = onPerf

    key(config.quality) {
        AvatarWebViewInstance(
            config = config,
            runtime = runtime,
            callbacks = callbacks,
            modifier = modifier
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AvatarWebViewInstance(
    config: AvatarWebConfig,
    runtime: AvatarRuntimeState,
    callbacks: AvatarCallbacks,
    modifier: Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val ready = remember { mutableStateOf(false) }
    val failed = remember { mutableStateOf(false) }
    val alive = remember { AtomicBoolean(true) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val paused = remember {
        mutableStateOf(!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    val lastSentMode = remember { mutableStateOf<String?>(null) }
    val lastSentExpression = remember { mutableStateOf<String?>(null) }
    val diagId = remember { AvatarDiagnosticsState.nextInstanceId() }

    fun runJs(script: String) {
        val wv = webViewRef.value ?: return
        if (failed.value || !alive.get()) return
        try {
            wv.evaluateJavascript(script, null)
        } catch (e: Exception) {
            Log.w(TAG, "evaluateJavascript failed: ${e.javaClass.simpleName}")
        }
    }

    fun probeDiagnostics() {
        val wv = webViewRef.value ?: return
        if (!alive.get()) return
        try {
            wv.evaluateJavascript(AVATAR_DIAG_PROBE_JS, ValueCallback { raw ->
                if (!alive.get()) return@ValueCallback
                val snapshot = parseAvatarProbe(raw)
                if (snapshot != null) {
                    AvatarDiagnosticsState.applySnapshot(diagId, snapshot)
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "diagnostics probe failed: ${e.javaClass.simpleName}")
        }
    }

    fun reportError(message: String) {
        if (!alive.get() || failed.value) return
        failed.value = true
        ready.value = false
        Log.w(TAG, "avatar error: $message")
        AvatarDiagnosticsState.onAvatarError(diagId, message)
        callbacks.onError(message)
        mainHandler.postDelayed({ probeDiagnostics() }, 180L)
    }

    // Live probes keep the internal Diagnostics screen truthful (talking state,
    // mouth weight, WebGL/GLB flags) even after the initial ready callback.
    LaunchedEffect(diagId) {
        while (alive.get()) {
            delay(750L)
            if (alive.get()) probeDiagnostics()
        }
    }

    DisposableEffect(Unit) {
        AvatarDiagnosticsState.startInstance(diagId, buildAvatarIndexUrl(config))
        onDispose {
            alive.set(false)
            AvatarDiagnosticsState.stopInstance(diagId)
            val wv = webViewRef.value
            webViewRef.value = null
            if (wv != null) {
                // Stop rAF + dispose WebGL geometries/materials/textures before WebView.destroy().
                try {
                    wv.evaluateJavascript(
                        "window.PoojaAvatar && window.PoojaAvatar.dispose && window.PoojaAvatar.dispose()",
                        null
                    )
                } catch (e: Exception) {}
                try { wv.stopLoading() } catch (e: Exception) {}
                try { wv.removeJavascriptInterface("PoojaNative") } catch (e: Exception) {}
                try { (wv.parent as? ViewGroup)?.removeView(wv) } catch (e: Exception) {}
                try { wv.destroy() } catch (e: Exception) {}
            }
        }
    }

    // Pause GPU rendering whenever the app is not in the foreground.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    paused.value = true
                    runJs("window.PoojaAvatar && PoojaAvatar.setPaused(true)")
                }
                Lifecycle.Event.ON_RESUME -> {
                    paused.value = false
                    runJs("window.PoojaAvatar && PoojaAvatar.setPaused(false)")
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // React to system memory pressure without crashing the app or WebView renderer.
    DisposableEffect(context) {
        val appContext = context.applicationContext
        val callback = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    runJs("window.PoojaAvatar && PoojaAvatar.reduceQuality('memory')")
                }
            }

            override fun onLowMemory() {
                runJs("window.PoojaAvatar && PoojaAvatar.reduceQuality('lowmem')")
            }

            override fun onConfigurationChanged(newConfig: Configuration) {}
        }
        try {
            appContext.registerComponentCallbacks(callback)
        } catch (e: Exception) {
            // Not fatal; avatar still works without low-memory hints.
        }
        onDispose {
            try {
                appContext.unregisterComponentCallbacks(callback)
            } catch (e: Exception) {}
        }
    }

    // Apply live settings (quality itself is handled by recreating the WebView).
    LaunchedEffect(ready.value, config.intensity, config.voiceSync, config.backgroundFx) {
        if (!ready.value) return@LaunchedEffect
        val intensity = String.format(Locale.US, "%.2f", config.intensity.coerceIn(0.4f, 1.6f))
        val cfg = "{\"intensity\":$intensity,\"voiceSync\":${config.voiceSync},\"backgroundFx\":${config.backgroundFx}}"
        runJs("window.PoojaAvatar && PoojaAvatar.setConfig($cfg)")
    }

    // Push state + speech snapshot on every relevant change (and right after load).
    LaunchedEffect(
        ready.value,
        runtime.mode,
        runtime.ttsActive,
        runtime.ttsSession,
        runtime.ttsSeq,
        runtime.ttsText,
        runtime.ttsRate,
        runtime.ttsRangeStart,
        runtime.ttsRangeEnd,
        runtime.expression,
        runtime.ttsAmplitudeSeq,
        runtime.ttsAudioMode
    ) {
        if (!ready.value) return@LaunchedEffect
        if (paused.value) {
            runJs("window.PoojaAvatar && PoojaAvatar.setPaused(true)")
        }
        if (lastSentMode.value != runtime.mode) {
            lastSentMode.value = runtime.mode
            runJs("window.PoojaAvatar && PoojaAvatar.setState(${jsQuote(runtime.mode)})")
        }
        if (lastSentExpression.value != runtime.expression) {
            lastSentExpression.value = runtime.expression
            runJs("window.PoojaAvatar && PoojaAvatar.setExpression(${jsQuote(runtime.expression)})")
        }
        val speechJson = buildString {
            append("{\"active\":").append(runtime.ttsActive)
            append(",\"session\":").append(runtime.ttsSession)
            append(",\"seq\":").append(runtime.ttsSeq)
            append(",\"text\":").append(jsQuote(runtime.ttsText.take(1600)))
            append(",\"rate\":").append(String.format(Locale.US, "%.3f", runtime.ttsRate.coerceIn(0.5f, 2.0f)))
            append(",\"rangeStart\":").append(runtime.ttsRangeStart.coerceAtLeast(0))
            append(",\"rangeEnd\":").append(runtime.ttsRangeEnd.coerceAtLeast(0))
            append(",\"amplitude\":").append(String.format(Locale.US, "%.4f", runtime.ttsAmplitude.coerceIn(0f, 1f)))
            append(",\"amplitudeSeq\":").append(runtime.ttsAmplitudeSeq)
            append(",\"audioMode\":").append(jsQuote(runtime.ttsAudioMode))
            append('}')
        }
        runJs("window.PoojaAvatar && PoojaAvatar.setSpeech($speechJson)")
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            var created: WebView? = null
            try {
                val wv = WebView(ctx)
                created = wv
                webViewRef.value = wv
                wv.setBackgroundColor(AndroidColor.TRANSPARENT)
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    databaseEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    javaScriptCanOpenWindowsAutomatically = false
                    mediaPlaybackRequiresUserGesture = false
                }

                val bridge = AvatarJsBridge(
                    onReady = { info ->
                        if (alive.get() && !failed.value) {
                            AvatarDiagnosticsState.onNativeCallback(diagId)
                            ready.value = true
                            Log.d(TAG, "avatar ready: $info")
                            callbacks.onReady(info)
                            probeDiagnostics()
                        }
                    },
                    onError = { message -> reportError(message) },
                    onPerf = { info ->
                        if (alive.get() && !failed.value) {
                            AvatarDiagnosticsState.onNativeCallback(diagId)
                            AvatarDiagnosticsState.onPerf(diagId, info)
                            Log.d(TAG, "avatar perf: $info")
                            callbacks.onPerf(info)
                            probeDiagnostics()
                        }
                    }
                )
                wv.addJavascriptInterface(bridge, "PoojaNative")

                val assetLoader = WebViewAssetLoader.Builder()
                    .addPathHandler(
                        "/assets/",
                        WebViewAssetLoader.AssetsPathHandler(ctx.applicationContext)
                    )
                    .build()

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest
                    ): WebResourceResponse? {
                        val url = request.url
                        val scheme = url.scheme?.lowercase(Locale.US)
                        if ((scheme == "http" || scheme == "https") && url.host != AVATAR_ASSET_HOST) {
                            // The avatar renderer is strictly offline: block any external request.
                            return WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                403,
                                "Blocked",
                                mapOf("Cache-Control" to "no-store"),
                                ByteArrayInputStream(ByteArray(0))
                            )
                        }
                        return assetLoader.shouldInterceptRequest(url)
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest
                    ): Boolean {
                        // Never navigate away from the local avatar page.
                        return true
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        Log.d(TAG, "page started: $url")
                        AvatarDiagnosticsState.onPageStarted(diagId, url.orEmpty())
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        Log.d(TAG, "page loaded: $url")
                        AvatarDiagnosticsState.onPageLoaded(diagId, url.orEmpty())
                        probeDiagnostics()
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError
                    ) {
                        val detail = "page load error ${error.errorCode}: ${error.description}"
                        Log.w(TAG, "resource error ${request.url}: $detail (mainFrame=${request.isForMainFrame})")
                        if (request.isForMainFrame) {
                            reportError(detail)
                        }
                    }

                    override fun onRenderProcessGone(
                        view: WebView,
                        detail: RenderProcessGoneDetail
                    ): Boolean {
                        Log.w(TAG, "avatar render process gone (crash=${detail.didCrash()})")
                        reportError("renderer process gone")
                        alive.set(false)
                        if (webViewRef.value === view) webViewRef.value = null
                        try { (view.parent as? ViewGroup)?.removeView(view) } catch (e: Exception) {}
                        try { view.destroy() } catch (e: Exception) {}
                        return true
                    }
                }

                wv.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                        val line = "console[${consoleMessage.messageLevel()}]: ${consoleMessage.message()} (${consoleMessage.lineNumber()})"
                        Log.d(TAG, line)
                        if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                            AvatarDiagnosticsState.onConsoleError(diagId, line)
                        }
                        return true
                    }
                }

                wv.loadUrl(buildAvatarIndexUrl(config))
                wv
            } catch (t: Throwable) {
                // Includes OutOfMemoryError or a missing/outdated WebView provider.
                Log.e(TAG, "WebView init failed: ${t.javaClass.simpleName}: ${t.message}")
                try { created?.destroy() } catch (e: Exception) {}
                webViewRef.value = null
                val reason = "webview init failed: ${t.javaClass.simpleName}"
                // Never mutate Compose state synchronously from a factory lambda.
                mainHandler.post { reportError(reason) }
                View(ctx)
            }
        },
        update = { view ->
            // The WebView updates through evaluateJavascript in the effects above.
            if (view is WebView && view.background == null) {
                view.setBackgroundColor(AndroidColor.TRANSPARENT)
            }
        }
    )
}
