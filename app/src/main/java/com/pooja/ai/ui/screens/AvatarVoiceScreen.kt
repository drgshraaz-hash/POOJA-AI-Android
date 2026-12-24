package com.pooja.ai.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pooja.ai.assistant.AssistantLauncher
import com.pooja.ai.assistant.AssistantMode
import com.pooja.ai.assistant.PoojaAssistantState
import com.pooja.ai.ui.components.AiCoreOrb
import com.pooja.ai.ui.components.AiUiState
import com.pooja.ai.ui.components.AvatarRuntimeState
import com.pooja.ai.ui.components.AvatarWebConfig
import com.pooja.ai.ui.components.AvatarWebView
import com.pooja.ai.ui.components.avatarVisualState
import com.pooja.ai.ui.components.isDarkPremiumTheme
import com.pooja.ai.ui.theme.DangerRed
import com.pooja.ai.ui.theme.NeonBlue
import com.pooja.ai.ui.theme.NeonCyan
import com.pooja.ai.ui.theme.NeonGreen
import com.pooja.ai.ui.theme.NeonPurple
import com.pooja.ai.viewmodel.SettingsViewModel
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private data class AvatarPalette(
    val onBackdrop: Color,
    val onBackdropMuted: Color,
    val card: Color,
    val cardBorder: Color,
    val chipBg: Color
)

private fun orbStateFor(mode: AssistantMode): AiUiState = when (mode) {
    AssistantMode.OFF -> AiUiState.IDLE
    AssistantMode.WAKE_WORD -> AiUiState.WAKE_WORD
    AssistantMode.LISTENING -> AiUiState.LISTENING
    AssistantMode.UNDERSTANDING, AssistantMode.THINKING -> AiUiState.PROCESSING
    AssistantMode.SPEAKING -> AiUiState.SPEAKING
    AssistantMode.ERROR -> AiUiState.ERROR
}

/**
 * Full-screen premium Voice experience (Phase 2): live 3D female avatar rendered
 * offline in a WebView, wired to the real assistant / TTS engine, with animated
 * blue-white ambient backdrop, captions and hands-free controls.
 *
 * Falls back to the built-in 2D orb automatically if WebView/WebGL/model loading
 * fails at any point (never leaves a blank screen).
 */
@Composable
fun AvatarVoiceScreen(
    settingsViewModel: SettingsViewModel,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val state = PoojaAssistantState
    var micGranted by remember { mutableStateOf(AssistantLauncher.hasMicPermission(context)) }
    var autoStartDone by remember { mutableStateOf(false) }
    var avatarReady by remember { mutableStateOf(false) }
    var avatarError by remember { mutableStateOf<String?>(null) }
    var avatarReloadKey by remember { mutableStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        micGranted = AssistantLauncher.hasMicPermission(context)
        if (micGranted) {
            if (settingsViewModel.alwaysReadyMode && settingsViewModel.wakeWordEnabled) {
                AssistantLauncher.start(context)
            } else {
                AssistantLauncher.listenNow(context)
            }
        }
    }

    fun requestMicPermissions() {
        val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        try {
            permissionLauncher.launch(permissions.toTypedArray())
        } catch (e: Exception) {
            // Permission dialog could not be shown.
        }
    }

    fun startOrListen() {
        if (!AssistantLauncher.hasMicPermission(context)) {
            requestMicPermissions()
            return
        }
        micGranted = true
        if (state.serviceActive) {
            if (state.isPaused) AssistantLauncher.resume(context) else AssistantLauncher.listenNow(context)
        } else {
            if (settingsViewModel.alwaysReadyMode && settingsViewModel.wakeWordEnabled) {
                AssistantLauncher.start(context)
            } else {
                AssistantLauncher.listenNow(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        micGranted = AssistantLauncher.hasMicPermission(context)
        AssistantLauncher.refreshIfActive(context)
        if (!autoStartDone &&
            micGranted &&
            settingsViewModel.alwaysReadyMode &&
            settingsViewModel.wakeWordEnabled
        ) {
            autoStartDone = true
            if (!state.serviceActive) AssistantLauncher.start(context)
        }
    }

    LaunchedEffect(settingsViewModel.alwaysReadyMode, settingsViewModel.wakeWordEnabled) {
        AssistantLauncher.refreshIfActive(context)
    }

    LaunchedEffect(Unit) {
        while (true) {
            micGranted = AssistantLauncher.hasMicPermission(context)
            delay(2000)
        }
    }

    val avatarConfig = AvatarWebConfig(
        quality = settingsViewModel.avatarQuality,
        intensity = settingsViewModel.avatarAnimationIntensity,
        voiceSync = settingsViewModel.avatarVoiceSyncEnabled,
        backgroundFx = settingsViewModel.avatarBackgroundFxEnabled
    )
    val runtime = AvatarRuntimeState(
        mode = avatarVisualState(state.mode),
        ttsActive = state.ttsActive,
        ttsSession = state.ttsSession,
        ttsSeq = state.ttsSeq,
        ttsText = state.ttsText,
        ttsRate = state.ttsRate,
        ttsRangeStart = state.ttsRangeStart,
        ttsRangeEnd = state.ttsRangeEnd,
        expression = state.expression,
        ttsAmplitude = state.ttsAmplitude,
        ttsAmplitudeSeq = state.ttsAmplitudeSeq,
        ttsAudioMode = state.ttsAudioMode
    )

    // If the 3D renderer never reports ready (or error) in time, fall back to 2D.
    // rememberUpdatedState is required: this effect is keyed only on quality, so
    // it must read the latest ready/error values after the 22s delay.
    val currentAvatarReady by rememberUpdatedState(avatarReady)
    val currentAvatarError by rememberUpdatedState(avatarError)
    LaunchedEffect(avatarConfig.quality, avatarReloadKey) {
        avatarReady = false
        avatarError = null
        delay(22_000)
        if (!currentAvatarReady && currentAvatarError == null) {
            avatarError = "3D avatar load timeout"
        }
    }

    val dark = isDarkPremiumTheme()
    val palette = if (dark) {
        AvatarPalette(
            onBackdrop = Color(0xFFF2F7FF),
            onBackdropMuted = Color(0xFFB9CDEB),
            card = Color(0xD10C1A38),
            cardBorder = Color(0x66BFE0FF),
            chipBg = Color(0xB30E1C3C)
        )
    } else {
        AvatarPalette(
            onBackdrop = Color(0xFF0A1930),
            onBackdropMuted = Color(0xFF36527A),
            card = Color(0xE0F7FAFF),
            cardBorder = Color(0x800066CC),
            chipBg = Color(0xE6FFFFFF)
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AvatarBackdrop(
            mode = state.mode,
            dark = dark,
            effectsEnabled = avatarConfig.backgroundFx,
            modifier = Modifier.fillMaxSize()
        )

        if (avatarError == null) {
            AvatarWebView(
                config = avatarConfig,
                runtime = runtime,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 48.dp, bottom = 196.dp),
                onReady = { avatarReady = true },
                onError = { message ->
                    avatarReady = false
                    avatarError = message.ifBlank { "avatar error" }
                }
            )
            if (!avatarReady) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(bottom = 140.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        color = NeonCyan,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "3D अवतार लोड हो रहा है…",
                        color = palette.onBackdropMuted,
                        fontSize = 11.sp
                    )
                }
            }
        } else {
            // Graceful fallback: the existing built-in 2D orb takes over the stage.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 24.dp, end = 24.dp, top = 56.dp, bottom = 196.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(modifier = Modifier.size(210.dp), contentAlignment = Alignment.Center) {
                    AiCoreOrb(
                        state = orbStateFor(state.mode),
                        modifier = Modifier.fillMaxSize()
                    )
                    Icon(
                        imageVector = if (micGranted) Icons.Default.Face else Icons.Default.MicOff,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(30.dp)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "3D अवतार लोड नहीं हो सका — सरल 2D मोड चालू है।",
                    color = palette.onBackdropMuted,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center
                )
                TextButton(
                    onClick = {
                        avatarReady = false
                        avatarError = null
                        avatarReloadKey += 1
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = palette.onBackdrop)
                ) {
                    Text(
                        text = "3D दोबारा कोशिश करें",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // ---------------- Top status row ----------------
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 12.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AvatarStatusChip(
                    mode = state.mode,
                    paused = state.isPaused,
                    micGranted = micGranted,
                    listeningNow = state.isListeningNow,
                    palette = palette
                )
                if (state.serviceActive) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.chipBg)
                            .border(1.dp, palette.cardBorder.copy(alpha = 0.6f), RoundedCornerShape(50))
                            .clickable {
                                if (state.isPaused) AssistantLauncher.resume(context)
                                else AssistantLauncher.pause(context)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (state.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = if (state.isPaused) "Resume" else "Pause",
                            tint = palette.onBackdrop,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (state.isPaused) "Resume" else "Pause",
                            color = palette.onBackdrop,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            // ---------------- Bottom overlay: captions + controls ----------------
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val pendingPrompt = state.pendingPrompt
                when {
                    pendingPrompt != null -> PendingPromptCard(
                        prompt = pendingPrompt,
                        palette = palette,
                        onConfirm = { AssistantLauncher.confirm(context) },
                        onCancel = { AssistantLauncher.cancel(context) }
                    )
                    !micGranted -> MicPermissionCard(
                        palette = palette,
                        onRequest = { requestMicPermissions() }
                    )
                    state.mode == AssistantMode.ERROR -> AvatarErrorCard(
                        status = state.statusText,
                        palette = palette,
                        onRetry = { startOrListen() },
                        onOpenSettings = onOpenSettings
                    )
                    else -> ConversationCaption(
                        replyText = state.replyText,
                        userText = state.userText,
                        statusText = state.statusForUi(),
                        palette = palette
                    )
                }

                Spacer(Modifier.height(8.dp))

                AvatarControlRow(
                    mode = state.mode,
                    paused = state.isPaused,
                    serviceActive = state.serviceActive,
                    micGranted = micGranted,
                    palette = palette,
                    onMicClick = { startOrListen() },
                    onEndClick = { AssistantLauncher.stop(context) },
                    onSettingsClick = onOpenSettings
                )

                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(1.dp)
                        .background(palette.onBackdropMuted.copy(alpha = 0.35f))
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Tannu & Tanvi Lights Studio",
                    color = palette.onBackdrop.copy(alpha = 0.74f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.3.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Backdrop (blue-white premium stage + animated ambient lighting + particles)
// ---------------------------------------------------------------------------

@Composable
private fun AvatarBackdrop(
    mode: AssistantMode,
    dark: Boolean,
    effectsEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val baseColors = if (dark) {
        listOf(Color(0xFF030814), Color(0xFF071A3E), Color(0xFF123B7D), Color(0xFF0B2252))
    } else {
        listOf(Color(0xFFF8FBFF), Color(0xFFE4EFFF), Color(0xFFC6DCFF), Color(0xFFEDF4FF))
    }
    val stateTint = when (mode) {
        AssistantMode.LISTENING, AssistantMode.WAKE_WORD -> NeonGreen
        AssistantMode.SPEAKING -> NeonCyan
        AssistantMode.THINKING, AssistantMode.UNDERSTANDING -> NeonPurple
        AssistantMode.ERROR -> DangerRed
        else -> NeonBlue
    }
    Box(modifier = modifier.background(Brush.verticalGradient(baseColors))) {
        if (effectsEnabled) {
            val transition = rememberInfiniteTransition(label = "avatar_backdrop")
            val phase by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(11000, easing = LinearEasing), RepeatMode.Restart),
                label = "phase"
            )
            val pulse by transition.animateFloat(
                initialValue = 0.55f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "pulse"
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val ang = phase * 2f * PI.toFloat()
                val cx = w * (0.5f + 0.045f * sin(ang))
                val cy = h * 0.37f

                // Central aura behind the avatar.
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            NeonCyan.copy(alpha = if (dark) 0.26f else 0.20f),
                            NeonBlue.copy(alpha = if (dark) 0.14f else 0.09f),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = w * 0.78f
                    ),
                    radius = w * 0.78f,
                    center = Offset(cx, cy)
                )
                // State-colored halo.
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            stateTint.copy(alpha = (if (dark) 0.24f else 0.16f) * pulse),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = w * 0.44f
                    ),
                    radius = w * 0.44f,
                    center = Offset(cx, cy)
                )
                // Drifting side ambient lights.
                val lx = w * (0.12f + 0.06f * sin(ang + 1.2f))
                val ly = h * (0.68f + 0.03f * cos(ang))
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            NeonPurple.copy(alpha = if (dark) 0.20f else 0.10f),
                            Color.Transparent
                        ),
                        center = Offset(lx, ly),
                        radius = w * 0.5f
                    ),
                    radius = w * 0.5f,
                    center = Offset(lx, ly)
                )
                val rx = w * (0.90f + 0.04f * sin(ang + 3.1f))
                val ry = h * (0.24f + 0.04f * cos(ang + 0.8f))
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (dark) 0.14f else 0.65f),
                            NeonBlue.copy(alpha = if (dark) 0.10f else 0.18f),
                            Color.Transparent
                        ),
                        center = Offset(rx, ry),
                        radius = w * 0.46f
                    ),
                    radius = w * 0.46f,
                    center = Offset(rx, ry)
                )

                // Floating light particles.
                val count = 26
                for (i in 0 until count) {
                    val sx = ((i * 73 + 17) % 101) / 101f
                    val sy = ((i * 37 + 11) % 97) / 97f
                    val driftX = sin(ang + i * 1.7f) * 10.dp.toPx()
                    val driftY = cos(ang + i * 1.1f) * 8.dp.toPx()
                    val px = (w * sx + driftX).coerceIn(0f, w)
                    val py = (h * sy * 0.78f + driftY).coerceIn(0f, h)
                    val dotRadius = (1.2f + (i % 3) * 0.7f) * density
                    val alpha = (0.16f + 0.30f * (0.5f + 0.5f * sin(ang * 2f + i * 0.9f)))
                    val dotColor = if (dark) {
                        if (i % 4 == 0) NeonCyan else Color.White
                    } else {
                        if (i % 3 == 0) NeonBlue else Color(0xFF7FB2FF)
                    }
                    drawCircle(
                        color = dotColor.copy(alpha = if (dark) alpha else alpha * 0.8f),
                        radius = dotRadius,
                        center = Offset(px, py)
                    )
                }
            }
        } else {
            // Background FX off: calm static gradient with a single soft glow.
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            NeonCyan.copy(alpha = if (dark) 0.18f else 0.14f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.5f, h * 0.37f),
                        radius = w * 0.78f
                    ),
                    radius = w * 0.78f,
                    center = Offset(w * 0.5f, h * 0.37f)
                )
            }
        }

        // Bottom scrim keeps captions and controls legible over the avatar.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(250.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            if (dark) Color(0xD9030814) else Color(0xD9F4F8FF)
                        )
                    )
                )
        )
    }
}

// ---------------------------------------------------------------------------
// Overlay widgets
// ---------------------------------------------------------------------------

@Composable
private fun AvatarStatusChip(
    mode: AssistantMode,
    paused: Boolean,
    micGranted: Boolean,
    listeningNow: Boolean,
    palette: AvatarPalette
) {
    val label: String
    val color: Color
    val icon: ImageVector
    when {
        paused -> {
            label = "Paused"
            color = Color(0xFFFFC857)
            icon = Icons.Default.Pause
        }
        !micGranted -> {
            label = "माइक अनुमति नहीं"
            color = DangerRed
            icon = Icons.Default.MicOff
        }
        mode == AssistantMode.LISTENING || mode == AssistantMode.WAKE_WORD -> {
            // "Hey Durgesh" only while real recognition is active; otherwise idle greeting.
            label = if (mode == AssistantMode.LISTENING && listeningNow) {
                "Hey Durgesh"
            } else {
                "Hello Durgesh"
            }
            color = if (mode == AssistantMode.LISTENING && listeningNow) NeonGreen else NeonBlue
            icon = if (mode == AssistantMode.LISTENING && listeningNow) Icons.Default.Hearing else Icons.Default.AutoAwesome
        }
        mode == AssistantMode.SPEAKING -> {
            label = "बोल रही हूँ"
            color = NeonCyan
            icon = Icons.Default.GraphicEq
        }
        mode == AssistantMode.THINKING || mode == AssistantMode.UNDERSTANDING -> {
            label = "सोच रही हूँ"
            color = NeonPurple
            icon = Icons.Default.AutoAwesome
        }
        mode == AssistantMode.ERROR -> {
            label = "त्रुटि"
            color = DangerRed
            icon = Icons.Default.ErrorOutline
        }
        else -> {
            label = "Hello Durgesh"
            color = NeonBlue
            icon = Icons.Default.AutoAwesome
        }
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(palette.chipBg)
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = palette.onBackdrop,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun ConversationCaption(
    replyText: String,
    userText: String,
    statusText: String,
    palette: AvatarPalette
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.card)
            .border(1.dp, palette.cardBorder.copy(alpha = 0.55f), RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (userText.isNotBlank()) {
            Text(
                text = "आप: $userText",
                color = palette.onBackdropMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(3.dp))
        }
        Text(
            text = replyText,
            color = palette.onBackdrop,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = statusText,
            color = palette.onBackdropMuted,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun PendingPromptCard(
    prompt: String,
    palette: AvatarPalette,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.card)
            .border(1.dp, Color(0xFFFFC857).copy(alpha = 0.55f), RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = "पुष्टि चाहिए (Confirmation)",
            color = Color(0xFFFFC857),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = prompt,
            color = palette.onBackdrop,
            fontSize = 12.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) {
                Text("Cancel", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Button(
                onClick = onConfirm,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFB7791F),
                    contentColor = Color.White
                )
            ) {
                Text("Confirm", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun MicPermissionCard(
    palette: AvatarPalette,
    onRequest: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.card)
            .border(1.dp, palette.cardBorder.copy(alpha = 0.55f), RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.MicOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Microphone अनुमति चाहिए",
                color = palette.onBackdrop,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Hands-free सुनने के लिए microphone अनुमति ज़रूरी है। माइक सिर्फ Assistant सक्रिय होने पर चालू होगा।",
            color = palette.onBackdropMuted,
            fontSize = 10.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onRequest,
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 12.dp)
        ) {
            Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Microphone अनुमति दें", fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
    }
}

@Composable
private fun AvatarErrorCard(
    status: String,
    palette: AvatarPalette,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.card)
            .border(1.dp, DangerRed.copy(alpha = 0.55f), RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = DangerRed,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "माफ़ कीजिए, कुछ गड़बड़ हो गई",
                color = palette.onBackdrop,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = status.ifBlank { "कृपया दोबारा कोशिश करें।" },
            color = palette.onBackdropMuted,
            fontSize = 11.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onRetry,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("फिर कोशिश करें", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            TextButton(
                onClick = onOpenSettings,
                modifier = Modifier.height(40.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = palette.onBackdrop)
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Settings", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun AvatarControlRow(
    mode: AssistantMode,
    paused: Boolean,
    serviceActive: Boolean,
    micGranted: Boolean,
    palette: AvatarPalette,
    onMicClick: () -> Unit,
    onEndClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "mic_pulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse"
    )
    val listening = mode == AssistantMode.LISTENING || mode == AssistantMode.SPEAKING
    val pulseColor = if (mode == AssistantMode.SPEAKING) NeonCyan else NeonGreen

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        // ---- End conversation ----
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
            IconButton(
                onClick = onEndClick,
                enabled = serviceActive,
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(palette.chipBg)
                    .border(
                        1.dp,
                        (if (serviceActive) DangerRed else palette.cardBorder).copy(alpha = if (serviceActive) 0.7f else 0.35f),
                        CircleShape
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.CallEnd,
                    contentDescription = "बातचीत खत्म करें",
                    tint = if (serviceActive) DangerRed else palette.onBackdropMuted.copy(alpha = 0.45f),
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = "खत्म करें",
                color = palette.onBackdropMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            )
        }

        // ---- Mic / listen ----
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1.15f)) {
            Box(modifier = Modifier.size(86.dp), contentAlignment = Alignment.Center) {
                if (listening) {
                    Box(
                        modifier = Modifier
                            .size(74.dp)
                            .scale(1f + 0.3f * pulse)
                            .clip(CircleShape)
                            .background(pulseColor.copy(alpha = 0.30f * (1f - pulse)))
                    )
                }
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(NeonBlue, NeonCyan)))
                        .border(2.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                        .clickable { onMicClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = when {
                            paused -> Icons.Default.PlayArrow
                            mode == AssistantMode.SPEAKING -> Icons.Default.GraphicEq
                            !micGranted -> Icons.Default.Mic
                            else -> Icons.Default.Mic
                        },
                        contentDescription = "बोलिए — माइक से पूछें",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            Text(
                text = when {
                    paused -> "जारी रखें"
                    mode == AssistantMode.LISTENING -> "सुन रही हूँ…"
                    mode == AssistantMode.SPEAKING -> "बोल रही हूँ…"
                    mode == AssistantMode.THINKING || mode == AssistantMode.UNDERSTANDING -> "सोच रही हूँ…"
                    !micGranted -> "माइक अनुमति"
                    else -> "बोलिए"
                },
                color = palette.onBackdrop,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // ---- Settings shortcut ----
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
            IconButton(
                onClick = onSettingsClick,
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(palette.chipBg)
                    .border(1.dp, palette.cardBorder.copy(alpha = 0.6f), CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings खोलें",
                    tint = palette.onBackdrop,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = "सेटिंग",
                color = palette.onBackdropMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
