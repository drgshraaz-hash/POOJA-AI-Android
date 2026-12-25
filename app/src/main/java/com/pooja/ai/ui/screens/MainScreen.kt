package com.pooja.ai.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pooja.ai.assistant.AssistantLauncher
import com.pooja.ai.assistant.AssistantMode
import com.pooja.ai.assistant.PoojaAssistantState
import com.pooja.ai.data.local.ChatMessageEntity
import com.pooja.ai.data.attachment.AttachmentRules
import com.pooja.ai.data.local.ConversationEntity
import com.pooja.ai.data.local.MemoryEntity
import com.pooja.ai.data.repository.AiAttachment
import com.pooja.ai.scanner.ScanFilter
import com.pooja.ai.ui.components.AiCoreOrb
import com.pooja.ai.ui.components.Animated2DAvatar
import com.pooja.ai.ui.components.AiUiState
import com.pooja.ai.ui.components.AudioWaveform
import com.pooja.ai.ui.components.AvatarRuntimeState
import com.pooja.ai.ui.components.AvatarWebConfig
import com.pooja.ai.ui.components.AvatarWebView
import com.pooja.ai.ui.components.GlassCard
import com.pooja.ai.ui.components.avatarVisualState
import com.pooja.ai.ui.components.MarkdownText
import com.pooja.ai.ui.components.PremiumBackground
import com.pooja.ai.ui.theme.DangerRed
import com.pooja.ai.ui.theme.NeonGreen
import com.pooja.ai.viewmodel.ChatViewModel
import com.pooja.ai.viewmodel.MemoryViewModel
import com.pooja.ai.viewmodel.ScannerViewModel
import com.pooja.ai.viewmodel.SettingsViewModel
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MainScreen(settingsViewModel: SettingsViewModel = viewModel()) {
    val chatViewModel: ChatViewModel = viewModel()
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Home", "Scan", "Voice", "Yaadein", "Chat")

    LaunchedEffect(showSettings) {
        if (!showSettings) chatViewModel.refreshConfig()
    }

    if (showSettings) {
        SettingsScreen(
            settingsViewModel = settingsViewModel,
            chatViewModel = chatViewModel,
            onBack = { showSettings = false },
            onOpenDiagnostics = {
                showSettings = false
                showDiagnostics = true
            },
            onOpenPrivacyCenter = {
                showSettings = false
                showPrivacy = true
            }
        )
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
    PremiumBackground {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "DREAM AI",
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 3.sp
                        )
                        Text(
                            text = "YOUR PERSONAL AI COMPANION",
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                            fontSize = 9.sp,
                            letterSpacing = 2.sp
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { showDiagnostics = true },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), CircleShape)
                        ) {
                            Icon(
                                Icons.Default.BugReport,
                                contentDescription = "Diagnostics",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        IconButton(
                            onClick = { showSettings = true },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), CircleShape)
                        ) {
                            Icon(
                                Icons.Default.Settings,
                                contentDescription = "Settings",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            },
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    tonalElevation = 0.dp
                ) {
                    tabs.forEachIndexed { index, title ->
                        NavigationBarItem(
                            icon = {
                                when (index) {
                                    0 -> Icon(Icons.Default.Home, contentDescription = title)
                                    1 -> Icon(Icons.Default.DocumentScanner, contentDescription = title)
                                    2 -> Icon(Icons.Default.Mic, contentDescription = title)
                                    3 -> Icon(Icons.Default.Book, contentDescription = title)
                                    4 -> Icon(Icons.Default.Chat, contentDescription = title)
                                }
                            },
                            label = { Text(title, fontSize = 10.sp) },
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (selectedTab) {
                    0 -> VoiceAssistantScreen(compact = true, settingsViewModel = settingsViewModel)
                    1 -> ScanScreen()
                    2 -> if (settingsViewModel.avatar3DEnabled) {
                        AvatarVoiceScreen(
                            settingsViewModel = settingsViewModel,
                            onOpenSettings = { showSettings = true }
                        )
                    } else {
                        // User turned 3D Avatar off: keep the original Voice UI.
                        VoiceAssistantScreen(compact = false, settingsViewModel = settingsViewModel)
                    }
                    3 -> YaadeinScreen()
                    4 -> ChatScreen(chatViewModel)
                }
            }
        }
    }
    if (showDiagnostics) {
        DiagnosticsScreen(
            onBack = { showDiagnostics = false },
            onOpenSettings = {
                showDiagnostics = false
                showSettings = true
            }
        )
    }
    if (showPrivacy) {
        PrivacyPermissionsScreen(
            settingsViewModel = settingsViewModel,
            onBack = { showPrivacy = false },
            onOpenSettings = {
                showPrivacy = false
                showSettings = true
            }
        )
    }
    }
}

private fun AssistantMode.toAiUiState(): AiUiState = when (this) {
    AssistantMode.OFF -> AiUiState.IDLE
    AssistantMode.WAKE_WORD -> AiUiState.WAKE_WORD
    AssistantMode.LISTENING -> AiUiState.LISTENING
    AssistantMode.UNDERSTANDING, AssistantMode.THINKING -> AiUiState.PROCESSING
    AssistantMode.SPEAKING -> AiUiState.SPEAKING
    AssistantMode.ERROR -> AiUiState.ERROR
}

fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

private fun readBatteryPercent(context: Context): Int {
    return try {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (level < 0 || scale <= 0) 0 else (level * 100) / scale
    } catch (e: Exception) {
        0
    }
}

private fun isNetworkOnline(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (e: Exception) {
        false
    }
}

@Composable
private fun StatusPill(
    icon: ImageVector,
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** Premium subtle studio credit shared by the voice and avatar screens. */
@Composable
private fun DreamStudioFooter(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
                            Color.Transparent
                        )
                    )
                )
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = "Tannu & Tanvi Lights Studio",
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.4.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
    }
}

/**
 * The single voice-assistant UI used by both Home and Voice tabs. It is driven
 * entirely by [PoojaAssistantState] / [com.pooja.ai.assistant.PoojaAssistantService]
 * so there is one recognizer, one wake-word loop and one mic indicator.
 */
@Composable
private fun VoiceAssistantScreen(compact: Boolean, settingsViewModel: SettingsViewModel) {
    val context = LocalContext.current
    val state = PoojaAssistantState
    var micGranted by remember { mutableStateOf(AssistantLauncher.hasMicPermission(context)) }
    var notifGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var batteryPct by remember { mutableStateOf(readBatteryPercent(context)) }
    var online by remember { mutableStateOf(isNetworkOnline(context)) }
    var autoStartDone by rememberSaveable { mutableStateOf(false) }
    var homeAvatarReady by remember { mutableStateOf(false) }
    var homeAvatarError by remember { mutableStateOf<String?>(null) }
    var homeAvatarReloadKey by remember { mutableStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        micGranted = AssistantLauncher.hasMicPermission(context)
        notifGranted = hasNotificationPermission(context)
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
        notifGranted = hasNotificationPermission(context)
        AssistantLauncher.refreshIfActive(context)
        if (!autoStartDone &&
            micGranted &&
            settingsViewModel.alwaysReadyMode &&
            settingsViewModel.wakeWordEnabled
        ) {
            autoStartDone = true
            if (!state.serviceActive) {
                AssistantLauncher.start(context)
            }
        }
        if (!autoStartDone && micGranted && !settingsViewModel.wakeWordEnabled) {
            // Without wake word there is no background listening; user starts manually.
            autoStartDone = true
        }
    }

    LaunchedEffect(settingsViewModel.alwaysReadyMode, settingsViewModel.wakeWordEnabled) {
        AssistantLauncher.refreshIfActive(context)
    }

    LaunchedEffect(Unit) {
        while (true) {
            online = isNetworkOnline(context)
            batteryPct = readBatteryPercent(context)
            micGranted = AssistantLauncher.hasMicPermission(context)
            notifGranted = hasNotificationPermission(context)
            delay(2500)
        }
    }

    val homeAvatarConfig = AvatarWebConfig(
        quality = settingsViewModel.avatarQuality,
        intensity = settingsViewModel.avatarAnimationIntensity,
        voiceSync = settingsViewModel.avatarVoiceSyncEnabled,
        backgroundFx = settingsViewModel.avatarBackgroundFxEnabled
    )
    val homeAvatarRuntime = AvatarRuntimeState(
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
    val currentHomeAvatarReady by rememberUpdatedState(homeAvatarReady)
    val currentHomeAvatarError by rememberUpdatedState(homeAvatarError)
    LaunchedEffect(settingsViewModel.avatar3DEnabled, settingsViewModel.avatarQuality, homeAvatarReloadKey) {
        if (!settingsViewModel.avatar3DEnabled) return@LaunchedEffect
        homeAvatarReady = false
        homeAvatarError = null
        delay(25_000)
        if (!currentHomeAvatarReady && currentHomeAvatarError == null) {
            homeAvatarError = "3D avatar load timeout"
        }
    }

    val uiState = state.mode.toAiUiState()
    val pillColor = MaterialTheme.colorScheme.primary
    val micStatusText = when {
        !micGranted -> "माइक अनुमति नहीं"
        state.isPaused -> "माइक Paused"
        state.serviceActive && state.mode == AssistantMode.WAKE_WORD -> "माइक सक्रिय"
        state.serviceActive && state.mode != AssistantMode.OFF -> "माइक ON"
        else -> "माइक OFF"
    }
    val micStatusColor = when {
        !micGranted -> MaterialTheme.colorScheme.error
        state.isPaused -> Color(0xFFFFC857)
        state.serviceActive && state.mode != AssistantMode.OFF -> NeonGreen
        else -> pillColor
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusPill(
                icon = if (online) Icons.Default.Wifi else Icons.Default.WifiOff,
                text = if (online) "Online" else "Offline",
                color = if (online) NeonGreen else Color(0xFFFFC857),
                modifier = Modifier.weight(1f)
            )
            StatusPill(
                icon = Icons.Default.BatteryFull,
                text = if (batteryPct > 0) "$batteryPct%" else "Battery —",
                color = pillColor,
                modifier = Modifier.weight(1f)
            )
            StatusPill(
                icon = if (micGranted && state.serviceActive) Icons.Default.Mic else Icons.Default.MicOff,
                text = micStatusText,
                color = micStatusColor,
                modifier = Modifier.weight(1.25f)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f), RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(
                        when (uiState) {
                            AiUiState.LISTENING -> NeonGreen
                            AiUiState.WAKE_WORD -> NeonGreen
                            AiUiState.PROCESSING -> MaterialTheme.colorScheme.tertiary
                            AiUiState.SPEAKING -> MaterialTheme.colorScheme.primary
                            AiUiState.ERROR -> DangerRed
                            AiUiState.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "DREAM CORE • ${state.mode.name}",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 10.sp,
                letterSpacing = 1.4.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        if (settingsViewModel.avatar3DEnabled && homeAvatarError == null) {
            // Main assistant screen now shows the real 3D DREAM AI avatar stage
            // (same WebView renderer + real TTS lip-sync as the Voice tab).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 300.dp else 340.dp)
                    .clip(RoundedCornerShape(28.dp))
            ) {
                AvatarWebView(
                    config = homeAvatarConfig,
                    runtime = homeAvatarRuntime,
                    modifier = Modifier.fillMaxSize(),
                    onReady = { homeAvatarReady = true },
                    onError = { message ->
                        homeAvatarReady = false
                        homeAvatarError = message.ifBlank { "avatar error" }
                    }
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable { startOrListen() }
                )
                if (!homeAvatarReady) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "3D अवतार लोड हो रहा है…",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        } else {
            // Active avatar: centralized-state animated 2D female avatar.
            // Works offline with no WebView/WebGL dependency; lip-sync is driven
            // by real TTS amplitude/playback flags from PoojaAssistantState.
            // Transparent, borderless full-bleed stage for the layered 2D avatar.
            // No rounded rectangle clip/backdrop is applied so the character
            // composites directly over the DREAM AI theme.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 300.dp else 340.dp)
            ) {
                Animated2DAvatar(
                    modifier = Modifier.fillMaxSize(),
                    intensity = settingsViewModel.avatarAnimationIntensity,
                    voiceSync = settingsViewModel.avatarVoiceSyncEnabled,
                    backgroundFx = settingsViewModel.avatarBackgroundFxEnabled,
                    onClick = { startOrListen() }
                )
            }
            if (settingsViewModel.avatar3DEnabled && homeAvatarError != null) {
                Text(
                    text = "3D अवतार लोड नहीं हो सका: $homeAvatarError — 2D मोड चालू है।",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                TextButton(
                    onClick = {
                        homeAvatarReady = false
                        homeAvatarError = null
                        homeAvatarReloadKey += 1
                    }
                ) {
                    Text("3D दोबारा कोशिश करें", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        AudioWaveform(
            state = uiState,
            modifier = Modifier.fillMaxWidth(0.9f),
            barCount = 30
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = state.statusForUi(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = when {
                state.pendingPrompt != null -> "स्क्रीन पर Confirm या Cancel दबाइए, या 'हाँ'/'नहीं' बोलिए।"
                !state.serviceActive -> "Wake Word और Hands-free के लिए नीचे 'बोलिए' दबाएँ।"
                state.isPaused -> "Listening Paused — माइक बंद है। Resume दबाकर फिर चालू करें।"
                state.mode == AssistantMode.WAKE_WORD -> "बस कहिए \"Hey DREAM\" या \"सुनो ड्रीम\" — फिर सीधे बोलिए।"
                state.mode == AssistantMode.LISTENING -> "बोलिए — आपकी बात अपने-आप समझ लूँगी।"
                state.mode == AssistantMode.SPEAKING -> "बीच में बोलकर मुझे रोक सकते हैं (Barge-in, डिवाइस पर निर्भर)।"
                state.mode == AssistantMode.THINKING || state.mode == AssistantMode.UNDERSTANDING -> "एक पल... जवाब तैयार कर रही हूँ।"
                state.mode == AssistantMode.ERROR -> "Settings > Assistant & Permissions में सेटअप जाँचें।"
                else -> "ऑनलाइन AI और सभी Offline Phone Commands तैयार हैं।"
            },
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))

        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 22.dp,
            contentPadding = 14.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "DREAM AI",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    letterSpacing = 1.5.sp,
                    fontWeight = FontWeight.Bold
                )
                if (state.providerInfo.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "• ${state.providerInfo}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (state.userText.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "आप: ${state.userText}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = state.replyText,
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 14.sp,
                maxLines = 7,
                overflow = TextOverflow.Ellipsis
            )
        }

        val pendingPrompt = state.pendingPrompt
        if (pendingPrompt != null) {
            Spacer(modifier = Modifier.height(10.dp))
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFFFFC857).copy(alpha = 0.45f), RoundedCornerShape(20.dp)),
                cornerRadius = 20.dp,
                contentPadding = 14.dp
            ) {
                Text(
                    text = "पुष्टि चाहिए (Confirmation)",
                    color = Color(0xFFFFC857),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = pendingPrompt,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { AssistantLauncher.cancel(context) },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Cancel", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Button(
                        onClick = { AssistantLauncher.confirm(context) },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFB7791F),
                            contentColor = Color.White
                        )
                    ) {
                        Text("Confirm", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }

        if (!micGranted) {
            Spacer(modifier = Modifier.height(10.dp))
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 20.dp,
                contentPadding = 14.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.MicOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Microphone अनुमति चाहिए",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Hands-free सुनने के लिए microphone अनुमति ज़रूरी है। माइक सिर्फ तब चालू होगा जब Assistant सक्रिय हो और हमेशा Notification व स्क्रीन पर दिखाई देगा।",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { requestMicPermissions() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(50)
                ) {
                    Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Microphone अनुमति दें", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        } else if (!notifGranted) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Notifications बंद हैं — Listening स्थिति और Pause/Stop बटन दिखाने के लिए Notifications चालू करें।",
                color = Color(0xFFFFC857),
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
            TextButton(onClick = { requestMicPermissions() }) {
                Text("Notifications चालू करें", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (state.recognizerInfo.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Speech Engine: ${state.recognizerInfo}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                textAlign = TextAlign.Center
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (!state.serviceActive || !micGranted) {
            Button(
                onClick = { startOrListen() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(Icons.Default.Mic, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("बोलिए", fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        if (state.isPaused) AssistantLauncher.resume(context)
                        else AssistantLauncher.pause(context)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                ) {
                    Icon(
                        if (state.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (state.isPaused) "Resume" else "Pause", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = { startOrListen() },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("बोलिए", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { AssistantLauncher.stop(context) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Stop", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        DreamStudioFooter()
        Spacer(modifier = Modifier.height(10.dp))
    }
}

@Composable
fun ScanScreen(viewModel: ScannerViewModel = viewModel()) {
    val context = LocalContext.current
    var title by rememberSaveable { mutableStateOf("") }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var localError by remember { mutableStateOf("") }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) {
            localError = ""
            viewModel.addImage(uri)
        } else if (!success) {
            localError = "Camera से photo नहीं ली जा सकी। दोबारा कोशिश करें।"
        }
    }

    fun launchCamera() {
        try {
            val dir = File(context.cacheDir, "scan_tmp").apply { mkdirs() }
            val file = File(dir, "scan_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            pendingCameraUri = null
            localError = "Camera खोलने में समस्या आई: ${e.localizedMessage ?: "अज्ञात त्रुटि"}"
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCamera()
        } else {
            localError = "Camera permission के बिना scan नहीं हो सकता। Settings > Permissions में Camera allow करें, या Gallery से Import करें।"
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            localError = ""
            viewModel.addImage(uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.DocumentScanner,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Document Scanner",
                            color = MaterialTheme.colorScheme.onBackground,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                        Text(
                            text = "Camera/Gallery → Auto crop → Filter → Multi-page PDF",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            localError = ""
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                launchCamera()
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !viewModel.processing,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Scan करें", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            localError = ""
                            galleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !viewModel.processing,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Gallery Import", fontSize = 12.sp)
                    }
                }
            }
        }

        if (viewModel.processing) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Document process हो रहा है...",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Filter / Enhancement",
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ScanFilter.values().forEach { option ->
                        FilterChip(
                            selected = viewModel.filter == option,
                            onClick = {
                                if (!viewModel.processing) viewModel.updateFilter(option)
                            },
                            label = { Text(option.label, fontSize = 10.sp, maxLines = 1) },
                            enabled = !viewModel.processing,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Pages: ${viewModel.pages.size}",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (viewModel.pages.isNotEmpty()) {
                        TextButton(
                            onClick = { viewModel.clearPages() },
                            enabled = !viewModel.processing
                        ) {
                            Text("सभी हटाएँ", fontSize = 11.sp)
                        }
                    }
                }
                if (viewModel.pages.isEmpty()) {
                    Text(
                        text = "अभी कोई page नहीं है। Camera से Scan करें या Gallery से document की photo Import करें।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(viewModel.pages) { index, bitmap ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .width(96.dp)
                                        .height(128.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                        .border(
                                            1.dp,
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                            RoundedCornerShape(12.dp)
                                        )
                                ) {
                                    Image(
                                        bitmap = bitmap.asImageBitmap(),
                                        contentDescription = "Page ${index + 1}",
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(4.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "Page ${index + 1}",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    IconButton(
                                        onClick = { viewModel.removePage(index) },
                                        enabled = !viewModel.processing,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Page हटाएँ",
                                            tint = DangerRed,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(40) },
                    label = { Text("Document का नाम (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        viewModel.savePdf(title)
                        if (viewModel.pages.isNotEmpty()) title = ""
                    },
                    enabled = viewModel.pages.isNotEmpty() && !viewModel.processing,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("PDF सेव करें (${viewModel.pages.size} pages)")
                }
            }
        }

        val shownMessage = localError.ifBlank { viewModel.message }
        if (shownMessage.isNotBlank()) {
            item {
                val isError = localError.isNotBlank()
                Text(
                    text = shownMessage,
                    color = if (isError) DangerRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                        .padding(10.dp)
                )
            }
        }

        item {
            Text(
                text = "सेव किए गए Documents (${viewModel.history.size})",
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )
        }

        if (viewModel.history.isEmpty()) {
            item {
                Text(
                    text = "अभी कोई saved PDF नहीं है।",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }
        } else {
            items(viewModel.history, key = { it.id }) { doc ->
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 18.dp,
                    contentPadding = 12.dp
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.PictureAsPdf,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = doc.title,
                                color = MaterialTheme.colorScheme.onBackground,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${doc.pageCount} pages • " +
                                    SimpleDateFormat("dd MMM yyyy, h:mm a", Locale.US).format(Date(doc.timestamp)),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(onClick = { viewModel.openDocument(doc) }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("खोलें", fontSize = 11.sp)
                        }
                        TextButton(onClick = { viewModel.shareDocument(doc) }) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Share", fontSize = 11.sp)
                        }
                        TextButton(onClick = { viewModel.deleteDocument(doc) }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = DangerRed
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("हटाएँ", fontSize = 11.sp, color = DangerRed)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun YaadeinScreen(viewModel: MemoryViewModel = viewModel()) {
    var titleInput by remember { mutableStateOf("") }
    var contentInput by remember { mutableStateOf("") }
    val selectedCategory = "Personal"
    var searchQuery by remember { mutableStateOf("") }
    var editingMemory by remember { mutableStateOf<MemoryEntity?>(null) }
    var pendingImportReplace by remember { mutableStateOf(false) }

    val memories = viewModel.memories

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackup(uri)
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val replace = pendingImportReplace
        pendingImportReplace = false
        if (uri != null) viewModel.importBackup(uri, replace)
    }
    var showClearConfirm by remember { mutableStateOf(false) }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("सभी यादें हटाएँ?") },
            text = {
                Text("यह ${memories.size} saved long-term memories को हमेशा के लिए delete कर देगा। Chat history अलग रहेगी। Backup export पहले कर सकते हैं।")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearAllMemories()
                        showClearConfirm = false
                    }
                ) { Text("हाँ, सभी हटाएँ", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }

    editingMemory?.let { memory ->
        var editTitle by remember(memory.id) { mutableStateOf(memory.title) }
        var editContent by remember(memory.id) { mutableStateOf(memory.content) }
        var editCategory by remember(memory.id) { mutableStateOf(memory.category) }
        AlertDialog(
            onDismissRequest = { editingMemory = null },
            title = { Text("याद संपादित करें") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        label = { Text("शीर्षक") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editContent,
                        onValueChange = { editContent = it },
                        label = { Text("विवरण") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editCategory,
                        onValueChange = { editCategory = it },
                        label = { Text("श्रेणी (Personal, Family, Work, Dates, Tasks, Preferences)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (editTitle.isNotBlank() && editContent.isNotBlank()) {
                            viewModel.updateMemory(
                                memory.copy(
                                    title = editTitle.trim(),
                                    content = editContent.trim(),
                                    category = editCategory.trim().ifBlank { memory.category }
                                )
                            )
                        }
                        editingMemory = null
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingMemory = null }) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "यादें (Long-Term Memory / Yaadein)",
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f)
            )
            if (memories.isNotEmpty()) {
                TextButton(onClick = { showClearConfirm = true }) {
                    Text("Clear All", color = MaterialTheme.colorScheme.error, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "बोलकर या लिखकर कहिए 'याद रखो कि ...' — DREAM AI इसे सहेज लेगा और बातचीत में याद रखेगा।",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp
        )
        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = {
                searchQuery = it
                viewModel.updateSearchQuery(it)
            },
            placeholder = { Text("यादें खोजें...") },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") }
        )

        Spacer(modifier = Modifier.height(10.dp))

        // ---------------- MEMORY BACKUP / RESTORE (SAF JSON) ----------------
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("Memory Backup / Restore", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    "यादों का versioned JSON backup कहीं भी सेव करें या दूसरी फ़ाइल से restore करें। Merge duplicates छोड़ता है; Replace पुरानी यादें बदल देता है।",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            try {
                                exportBackupLauncher.launch("dream-ai-memories-backup.json")
                            } catch (e: Exception) {
                                // Picker unavailable; feedback is shown by ViewModel only on write.
                            }
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    ) {
                        Text("Export Backup", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            pendingImportReplace = false
                            try {
                                importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            } catch (e: Exception) {
                            }
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    ) {
                        Text("Restore (Merge)", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        pendingImportReplace = true
                        try {
                            importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        } catch (e: Exception) {
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Restore (Replace All)", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
                if (viewModel.backupFeedback.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        viewModel.backupFeedback,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 10.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("नई बात याद रखें", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    placeholder = { Text("शीर्षक (Title)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = contentInput,
                    onValueChange = { contentInput = it },
                    placeholder = { Text("विवरण जो DREAM AI को याद रखना चाहिए...") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (titleInput.isNotBlank() && contentInput.isNotBlank()) {
                            viewModel.addMemory(selectedCategory, titleInput, contentInput)
                            titleInput = ""
                            contentInput = ""
                        }
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Save")
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("याद रखो")
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("सुरक्षित यादें", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (memories.isEmpty()) {
                item {
                    Text(
                        text = "अभी कोई याद सेव नहीं है।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
            items(memories) { memory ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = memory.title, style = MaterialTheme.typography.titleMedium)
                            Text(text = memory.content, style = MaterialTheme.typography.bodyMedium)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "श्रेणी: ${memory.category}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { editingMemory = memory }) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "Edit",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = { viewModel.deleteMemory(memory) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(viewModel: ChatViewModel = viewModel()) {
    val state by viewModel.state.collectAsState()
    var textInput by rememberSaveable { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var editTarget by remember { mutableStateOf<ChatMessageEntity?>(null) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var replaceAttachmentIndex by remember { mutableStateOf<Int?>(null) }

    // Multi-select gallery / files picker (images + PDF; provider policy still blocks non-Gemini/Auto).
    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.attachUris(uris)
    }
    val replaceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val index = replaceAttachmentIndex
        replaceAttachmentIndex = null
        if (uri != null && index != null) viewModel.replaceAttachment(index, uri)
    }
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) {
            viewModel.attachUri(uri)
        }
    }
    fun createCameraUri(): Uri? = try {
        val dir = File(context.cacheDir, "chat_camera").apply { mkdirs() }
        val file = File(dir, "dream_photo_${System.currentTimeMillis()}.jpg")
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    } catch (e: Exception) {
        null
    }
    fun launchCameraCapture() {
        val uri = createCameraUri()
        if (uri == null) {
            viewModel.reportError("Camera के लिए temp file नहीं बन सकी। Gallery से image चुनें।")
            return
        }
        pendingCameraUri = uri
        try {
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            pendingCameraUri = null
            viewModel.reportError("Camera app उपलब्ध नहीं है या खुल नहीं सका। Gallery से image चुनें।")
        }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            viewModel.reportError("Camera permission नहीं मिली — आप Gallery से image चुन सकते हैं।")
        }
    }

    fun attachmentsAllowedOrExplain(): Boolean {
        val error = AttachmentRules.providerAttachmentError(state.activeProvider)
        if (error != null) {
            viewModel.reportError(error)
            return false
        }
        return true
    }
    fun launchGalleryPicker() {
        if (!attachmentsAllowedOrExplain()) return
        try {
            galleryLauncher.launch(arrayOf("image/*", "application/pdf"))
        } catch (e: Exception) {
            viewModel.reportError("Gallery/Files picker उपलब्ध नहीं है। दोबारा कोशिश करें।")
        }
    }
    fun launchCameraPicker() {
        if (!attachmentsAllowedOrExplain()) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            launchCameraCapture()
        } else {
            try {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            } catch (e: Exception) {
                viewModel.reportError("Camera permission request नहीं दिख सकी। Gallery से image चुनें।")
            }
        }
    }
    fun launchReplacePicker(index: Int) {
        if (!attachmentsAllowedOrExplain()) return
        replaceAttachmentIndex = index
        try {
            replaceLauncher.launch(arrayOf("image/*", "application/pdf"))
        } catch (e: Exception) {
            replaceAttachmentIndex = null
            viewModel.reportError("File picker उपलब्ध नहीं है। पुरानी attachment बनी रहेगी।")
        }
    }

    LaunchedEffect(
        state.messages.size,
        state.streamingText?.length,
        state.isGenerating,
        state.isSending,
        state.isProcessingAttachment
    ) {
        val lastIndex = listState.layoutInfo.totalItemsCount - 1
        if (lastIndex >= 0) {
            listState.animateScrollToItem(lastIndex)
        }
    }

    val assistantMessageIds = remember(state.messages) {
        state.messages.filter { it.role != "user" }.map { it.id }
    }
    val lastAssistantId = assistantMessageIds.lastOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp)
    ) {
        // ---------------- HEADER ----------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "DREAM CHAT",
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.5.sp
                )
                Text(
                    text = "${state.activeProvider.label} • ${state.personality.title}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = { showHistory = true }) {
                Icon(
                    Icons.Default.History,
                    contentDescription = "Chat History",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(onClick = { viewModel.newChat() }) {
                Icon(
                    Icons.Default.AddComment,
                    contentDescription = "New Chat",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        // ---------------- MESSAGES ----------------
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.messages.isEmpty() && !state.isGenerating) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(42.dp)
                        )
                        Text(
                            text = "नमस्ते! मैं DREAM AI हूँ। आज आपकी क्या सहायता करूँ?",
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Gemini, DeepSeek या Auto Mode से सवाल पूछें, Image/PDF भेजें, या फोन कमांड दें (जैसे \"टॉर्च ऑन करो\", \"Home Minister को कॉल करो\")।",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(4.dp))
                        listOf(
                            "AI कैसे काम करता है, आसान भाषा में बताओ",
                            "DeepSeek से पूछो कि AI क्या है",
                            "टॉर्च ऑन करो",
                            "Home Minister को कॉल करो"
                        ).forEach { suggestion ->
                            OutlinedButton(
                                onClick = { viewModel.sendMessage(suggestion) },
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(suggestion, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            items(state.messages, key = { it.id }) { msg ->
                val isUser = msg.role == "user"
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 300.dp)
                            .clip(
                                RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = if (isUser) 16.dp else 4.dp,
                                    bottomEnd = if (isUser) 4.dp else 16.dp
                                )
                            )
                            .background(
                                if (isUser) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .padding(12.dp)
                    ) {
                        if (isUser) {
                            Text(
                                text = msg.text,
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontSize = 14.sp
                            )
                        } else {
                            MarkdownText(
                                text = msg.text,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    if (!isUser && msg.providerInfo.isNotBlank()) {
                        Text(
                            text = msg.providerInfo,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 9.sp,
                            modifier = Modifier.padding(start = 6.dp, top = 2.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (isUser) {
                            IconButton(
                                onClick = { editTarget = msg },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = "Edit message",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(msg.text))
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = "Copy message",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(msg.text))
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = "Copy reply",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            if (msg.id == lastAssistantId && !state.isGenerating) {
                                IconButton(
                                    onClick = { viewModel.regenerate() },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = "Regenerate",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (state.isGenerating) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 300.dp)
                                .clip(
                                    RoundedCornerShape(
                                        topStart = 16.dp,
                                        topEnd = 16.dp,
                                        bottomStart = 4.dp,
                                        bottomEnd = 16.dp
                                    )
                                )
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(12.dp)
                        ) {
                            val streaming = state.streamingText
                            if (streaming.isNullOrEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = state.statusText.ifBlank { "DREAM AI सोच रहा है..." },
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp
                                    )
                                }
                            } else {
                                MarkdownText(
                                    text = streaming,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        if (!state.statusText.isBlank()) {
                            Text(
                                text = state.statusText,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 9.sp,
                                modifier = Modifier.padding(start = 6.dp, top = 2.dp)
                            )
                        }
                    }
                }
            }

            state.error?.let { error ->
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { viewModel.clearError() },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Dismiss error",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // ---------------- ATTACHMENT PROGRESS / PREVIEWS ----------------
        if (state.isProcessingAttachment || state.isSending) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (state.isProcessingAttachment) {
                        state.attachmentStatus.ifBlank { "Attachment तैयार हो रहा है..." }
                    } else {
                        state.statusText.ifBlank { "संदेश भेजा जा रहा है..." }
                    },
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (state.pendingAttachments.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(state.pendingAttachments) { index, attachment ->
                    AttachmentPreviewCard(
                        attachment = attachment,
                        enabled = !state.isBusy,
                        onReplace = { launchReplacePicker(index) },
                        onRemove = { viewModel.removeAttachment(index) }
                    )
                }
            }
            if (!state.attachmentsSupported) {
                Text(
                    text = "Image/PDF केवल Gemini (या Auto Mode) के साथ भेजी जा सकती हैं।",
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }
            Spacer(Modifier.height(4.dp))
        }

        // ---------------- INPUT ----------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            IconButton(
                onClick = { launchGalleryPicker() },
                enabled = !state.isBusy,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    Icons.Default.AttachFile,
                    contentDescription = "Attach images or PDF",
                    tint = if (state.isBusy) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary
                )
            }
            IconButton(
                onClick = { launchCameraPicker() },
                enabled = !state.isBusy,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    Icons.Default.PhotoCamera,
                    contentDescription = "Camera से photo जोड़ें",
                    tint = if (state.isBusy) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary
                )
            }
            OutlinedTextField(
                value = textInput,
                onValueChange = { textInput = it },
                placeholder = {
                    Text(
                        when {
                            state.isGenerating -> "जवाब आ रहा है..."
                            state.isProcessingAttachment -> "Attachment तैयार हो रहा है..."
                            state.isSending -> "भेजा जा रहा है..."
                            else -> "DREAM AI से कुछ भी पूछें..."
                        },
                        fontSize = 13.sp
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp),
                shape = RoundedCornerShape(24.dp),
                maxLines = 5
            )
            FloatingActionButton(
                onClick = {
                    if (state.isGenerating) {
                        viewModel.stopGeneration()
                    } else if (!state.isBusy) {
                        val hasAttachments = state.pendingAttachments.isNotEmpty()
                        if (textInput.isNotBlank() || hasAttachments) {
                            val sent = viewModel.sendMessage(textInput)
                            if (sent) textInput = ""
                        }
                    }
                },
                modifier = Modifier.size(50.dp),
                containerColor = if (state.isGenerating) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary
            ) {
                when {
                    state.isGenerating -> Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "Stop generating",
                        tint = MaterialTheme.colorScheme.onError
                    )
                    state.isSending || state.isProcessingAttachment -> CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    else -> Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = "Send",
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }
    }

    // ---------------- HISTORY SHEET ----------------
    if (showHistory) {
        ModalBottomSheet(
            onDismissRequest = { showHistory = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Chat History",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            viewModel.newChat()
                            showHistory = false
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New Chat", fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = { viewModel.setSearchQuery(it) },
                    placeholder = { Text("Chats खोजें (title या message)...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(10.dp))
                val displayed = if (state.searchQuery.isBlank()) state.conversations else state.searchResults
                if (displayed.isEmpty()) {
                    Text(
                        text = if (state.searchQuery.isBlank()) "अभी कोई chat नहीं है।"
                        else "इस खोज से कोई chat नहीं मिली।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
                val dateFormat = remember {
                    SimpleDateFormat("d MMM, h:mm a", Locale("hi", "IN"))
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(displayed, key = { it.id }) { conversation ->
                        val selected = conversation.id == state.activeConversationId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else Color.Transparent
                                )
                                .clickable {
                                    viewModel.selectConversation(conversation.id)
                                    showHistory = false
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = conversation.title,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = dateFormat.format(Date(conversation.updatedAt)),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.sp
                                )
                            }
                            IconButton(
                                onClick = { renameTarget = conversation },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = "Rename",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = { deleteTarget = conversation },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------------- DIALOGS ----------------
    renameTarget?.let { conversation ->
        var newTitle by remember(conversation.id) { mutableStateOf(conversation.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Chat का नाम बदलें") },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    singleLine = true,
                    label = { Text("Title") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameConversation(conversation.id, newTitle)
                        renameTarget = null
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    deleteTarget?.let { conversation ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Chat delete करें?") },
            text = { Text("\"${conversation.title}\" और उसके सारे messages हमेशा के लिए हट जाएँगे।") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteConversation(conversation.id)
                        deleteTarget = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }

    editTarget?.let { message ->
        var editedText by remember(message.id) {
            mutableStateOf(AttachmentRules.userPromptFromStored(message.text))
        }
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("Message edit करें") },
            text = {
                OutlinedTextField(
                    value = editedText,
                    onValueChange = { editedText = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 6
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = message
                        editTarget = null
                        viewModel.editAndResend(target.id, editedText)
                    }
                ) { Text("Save & Resend") }
            },
            dismissButton = {
                TextButton(onClick = { editTarget = null }) { Text("Cancel") }
            }
        )
    }
}

/** Compact thumbnail/chip preview for a pending image/PDF attachment with replace + remove. */
@Composable
private fun AttachmentPreviewCard(
    attachment: AiAttachment,
    enabled: Boolean,
    onReplace: () -> Unit,
    onRemove: () -> Unit
) {
    val thumbnail = remember(attachment.base64, attachment.mimeType) {
        if (!AttachmentRules.isImage(attachment.mimeType)) {
            null
        } else {
            try {
                val bytes = Base64.decode(attachment.base64, Base64.DEFAULT)
                val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
    Column(
        modifier = Modifier
            .width(96.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
            .border(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                RoundedCornerShape(14.dp)
            )
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail,
                    contentDescription = attachment.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    Icons.Default.Description,
                    contentDescription = "PDF attachment",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = attachment.name,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 9.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            TextButton(
                onClick = onReplace,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                modifier = Modifier.height(24.dp)
            ) {
                Text("बदलें", fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
            }
            IconButton(
                onClick = onRemove,
                enabled = enabled,
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Remove attachment",
                    tint = if (enabled) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}
