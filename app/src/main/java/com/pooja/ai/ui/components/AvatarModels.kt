package com.pooja.ai.ui.components

import com.pooja.ai.assistant.AssistantMode
import com.pooja.ai.data.settings.AvatarQuality
import java.util.Locale

const val AVATAR_ASSET_HOST = "appassets.androidplatform.net"
const val AVATAR_ASSET_BASE = "https://$AVATAR_ASSET_HOST/assets/avatar/index.html"

data class AvatarWebConfig(
    val quality: AvatarQuality,
    val intensity: Float,
    val voiceSync: Boolean,
    val backgroundFx: Boolean
)

/** Snapshot of assistant/TTS state pushed to the WebGL renderer. */
data class AvatarRuntimeState(
    val mode: String,
    val ttsActive: Boolean,
    val ttsSession: Int,
    val ttsSeq: Int,
    val ttsText: String,
    val ttsRate: Float,
    val ttsRangeStart: Int,
    val ttsRangeEnd: Int,
    val expression: String = "neutral",
    val ttsAmplitude: Float = 0f,
    val ttsAmplitudeSeq: Int = 0,
    val ttsAudioMode: String = "idle"
)

/** Maps the real assistant engine mode to one of the avatar's five visual states. */
fun avatarVisualState(mode: AssistantMode): String = when (mode) {
    AssistantMode.OFF, AssistantMode.WAKE_WORD -> "idle"
    AssistantMode.LISTENING -> "listening"
    AssistantMode.UNDERSTANDING, AssistantMode.THINKING -> "thinking"
    AssistantMode.SPEAKING -> "speaking"
    AssistantMode.ERROR -> "error"
}

/** Local-only asset URL (served through WebViewAssetLoader, never the network). */
fun buildAvatarIndexUrl(config: AvatarWebConfig): String {
    val intensity = config.intensity.coerceIn(0.4f, 1.6f)
    val query = "quality=${config.quality.prefValue}" +
        "&intensity=${String.format(Locale.US, "%.2f", intensity)}" +
        "&sync=${if (config.voiceSync) 1 else 0}" +
        "&fx=${if (config.backgroundFx) 1 else 0}"
    return "$AVATAR_ASSET_BASE?$query"
}
