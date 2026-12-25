package com.pooja.ai.ui.components

/** Which avatar renderer is active in the shipped app. */
enum class AvatarRendererKind(val label: String) {
    ANIMATED_2D("Animated 2D Female (layered illustration, Compose Canvas)"),
    LEGACY_3D("Legacy 3D WebGL/GLB (experimental rollback)"),
    LIVE2D_CUBISM("Live2D Cubism (external SDK/model required)")
}

/** Honest availability state of the optional Live2D Cubism runtime boundary. */
data class Live2DBoundaryStatus(
    val available: Boolean,
    val runtimeBundled: Boolean,
    val modelBundled: Boolean,
    val reason: String
)

/**
 * Explicit runtime/asset boundary for avatar renderers.
 *
 * The shipped active avatar is the in-house illustrated layered 2D renderer
 * ([Animated2DAvatar]) controlled by [Avatar2DStateController]. It draws
 * generated PNG body parts from `assets/avatar2d` with independent per-part
 * transforms and falls back to the built-in vector renderer if loading fails.
 * It needs no external SDK, network, WebView or licensed assets.
 *
 * Live2D Cubism integration is intentionally gated behind this boundary because
 * the Cubism SDK Core and any Live2D model are separately licensed and are not
 * present in this repository/APK. [probeLive2D] checks the real asset paths and
 * reports unavailable until a licensed runtime + model are actually bundled;
 * the app never pretends Live2D is active.
 */
object AvatarRuntimeBoundary {
    const val LIVE2D_RUNTIME_LIBRARY = "libLive2DCubismCore.so"
    const val LIVE2D_MODEL_MANIFEST = "avatar/live2d/model3.json"

    /** Files required for a real Live2D Cubism model + native core. */
    val requiredAssets: List<String> = listOf(
        LIVE2D_MODEL_MANIFEST,
        "avatar/live2d/pooja.model3.json",
        "avatar/live2d/pooja.moc3",
        "avatar/live2d/pooja.physics3.json",
        "avatar/live2d/pooja.cdi3.json"
    )

    fun activeRenderer(): AvatarRendererKind = AvatarRendererKind.ANIMATED_2D

    fun live2dUnavailableReason(): String =
        "Live2D Cubism SDK Core और licensed model इस APK में bundled नहीं हैं (अलग license/runtime चाहिए)। " +
            "इसलिए DREAM AI अपना centralized-state animated 2D female avatar इस्तेमाल करती है — " +
            "कोई नकली Live2D status नहीं दिखाया जाता।"

    /**
     * Probes real asset existence via [assetExists]; the Android integration
     * passes `assets.open(path)` probing. Returns available only when every
     * required Live2D asset is actually present (runtime native lib is checked
     * separately by the embedding layer).
     */
    fun probeLive2D(assetExists: (String) -> Boolean): Live2DBoundaryStatus {
        val allAssets = requiredAssets.all { path ->
            try {
                assetExists(path)
            } catch (e: Exception) {
                false
            }
        }
        val runtimeBundled = false // no licensed libLive2DCubismCore.so packaged
        val available = allAssets && runtimeBundled
        return Live2DBoundaryStatus(
            available = available,
            runtimeBundled = runtimeBundled,
            modelBundled = allAssets,
            reason = if (available) "Live2D Cubism ready" else live2dUnavailableReason()
        )
    }
}
