package com.pooja.ai.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pooja.ai.assistant.PoojaAssistantState
import com.pooja.ai.ui.components.AvatarDiagnosticsState
import com.pooja.ai.ui.components.DiagnosticItem
import com.pooja.ai.ui.components.DiagnosticStatus
import com.pooja.ai.ui.components.DiagnosticsInput
import com.pooja.ai.ui.components.GlassCard
import com.pooja.ai.ui.components.PremiumBackground
import com.pooja.ai.ui.components.buildDiagnosticItems
import com.pooja.ai.ui.components.isDarkPremiumTheme
import com.pooja.ai.ui.theme.DangerRed
import com.pooja.ai.ui.theme.NeonGreen
import com.pooja.ai.ui.theme.NeonCyan

/**
 * Internal DREAM AI diagnostics. Every row is derived from real runtime state:
 * WebView/JS/WebGL/GLB callbacks, recognizer state, continuous-loop flags and
 * actual TTS playback events. Known errors are shown verbatim — nothing is
 * silently hidden or marked successful without evidence.
 */
@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {}
) {
    BackHandler { onBack() }

    val state = PoojaAssistantState
    val avatar = AvatarDiagnosticsState
    val input = DiagnosticsInput(
        serviceActive = state.serviceActive,
        paused = state.isPaused,
        mode = state.mode.name,
        recognitionActive = state.recognitionActive,
        continuousSetting = state.continuousConversation,
        recognizerInfo = state.recognizerInfo,
        recognizerEvent = state.lastRecognizerEvent,
        restartCount = state.recognizerRestartCount,
        ttsActive = state.ttsActive,
        ttsAudioMode = state.ttsAudioMode,
        ttsAmplitude = state.ttsAmplitude,
        voiceOutputEnabled = true,
        avatarVoiceSyncEnabled = true,
        avatarMounted = avatar.mounted,
        avatarHasSnapshot = avatar.hasSnapshot,
        webViewUrl = avatar.webViewUrl,
        pageLoaded = avatar.pageLoaded,
        webGlInitialized = avatar.webGlInitialized,
        webGlVersion = avatar.webGlVersion,
        glbLoaded = avatar.glbLoaded,
        avatarReady = avatar.avatarReady,
        morphTargetsDetected = avatar.morphTargetsDetected,
        morphTargetCount = avatar.morphTargetCount,
        morphMeshCount = avatar.morphMeshCount,
        jointCount = avatar.jointCount,
        jsBridgeConnected = avatar.jsBridgeConnected,
        avatarVersion = avatar.bridgeVersion,
        jsFailed = avatar.jsFailed,
        jsTalking = avatar.jsTalking,
        jsMouthWeight = avatar.jsMouthWeight,
        jsSpeechAudioMode = avatar.jsSpeechAudioMode,
        jsSpeechAmplitude = avatar.jsSpeechAmplitude,
        jsFps = avatar.jsFps,
        avatarError = avatar.lastError
    )
    val items = remember(input) { buildDiagnosticItems(input) }
    val dark = isDarkPremiumTheme()
    val errors = buildList {
        avatar.lastError?.takeIf { it.isNotBlank() }?.let { add("Avatar: $it") }
        avatar.lastConsoleError?.takeIf { it.isNotBlank() }?.let { add("JS console: $it") }
        state.lastError?.takeIf { it.isNotBlank() }?.let { add("Voice/TTS: $it") }
    }

    // Full-screen overlay: consume pointer events so the live avatar WebView
    // kept mounted underneath cannot receive touches by accident.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
    ) {
        PremiumBackground {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.Default.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "DREAM AI • DIAGNOSTICS",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp
                        )
                        Text(
                            text = "Internal runtime status • real values only",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, contentPadding = 12.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.BugReport,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Runtime Checks",
                                color = MaterialTheme.colorScheme.onBackground,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = if (avatar.pageLoaded) "LIVE" else "WAITING",
                                color = if (avatar.pageLoaded) NeonGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                    }

                    items.forEach { item -> DiagnosticRow(item) }

                    GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, contentPadding = 12.dp) {
                        Text(
                            text = "Last Errors",
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        if (errors.isEmpty()) {
                            Text(
                                text = "कोई error दर्ज नहीं (none recorded)",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        } else {
                            errors.forEach { line ->
                                Text(
                                    text = "• $line",
                                    color = DangerRed,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = {
                                    AvatarDiagnosticsState.clearErrors()
                                    PoojaAssistantState.lastError = null
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                            ) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Clear Errors", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = onOpenSettings,
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                            ) {
                                Text("Settings", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, contentPadding = 12.dp) {
                        Text(
                            text = "Raw Runtime Details",
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        val details = listOf(
                            "Avatar mounted: ${if (avatar.mounted) "YES" else "NO"}",
                            "Avatar URL: ${avatar.webViewUrl.ifBlank { "—" }}",
                            "Avatar API present: ${if (avatar.jsApiPresent) "YES" else "NO"}",
                            "Avatar version: ${avatar.bridgeVersion.ifBlank { "—" }}",
                            "WebGL version: ${avatar.webGlVersion.ifBlank { "—" }}",
                            "Renderer FPS: ${"%.1f".format(avatar.jsFps)}",
                            "Last perf: ${avatar.lastPerf.ifBlank { "—" }}",
                            "Recognizer engine: ${state.recognizerInfo.ifBlank { "—" }}",
                            "Recognizer event: ${state.lastRecognizerEvent}",
                            "Recognizer restarts: ${state.recognizerRestartCount}",
                            "Status: ${state.statusForUi()}",
                            "TTS audio mode: ${state.ttsAudioMode}",
                            "TTS amplitude: ${"%.3f".format(state.ttsAmplitude)}",
                            "TTS range: ${state.ttsRangeStart}..${state.ttsRangeEnd}",
                            "TTS session/seq: ${state.ttsSession}/${state.ttsSeq}"
                        )
                        details.forEach { line ->
                            Text(
                                text = line,
                                color = if (dark) Color(0xFFB9CDEB) else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(item: DiagnosticItem) {
    val color = when (item.status) {
        DiagnosticStatus.PASS -> NeonGreen
        DiagnosticStatus.FAIL -> DangerRed
        DiagnosticStatus.UNKNOWN -> NeonCyan
    }
    val statusLabel = when (item.status) {
        DiagnosticStatus.PASS -> "OK"
        DiagnosticStatus.FAIL -> "FAILED"
        DiagnosticStatus.UNKNOWN -> "NOT CHECKED"
    }
    GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 11.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.label,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.detail,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = item.value,
                    color = color,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = statusLabel,
                    color = color.copy(alpha = 0.85f),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp
                )
            }
        }
    }
}
