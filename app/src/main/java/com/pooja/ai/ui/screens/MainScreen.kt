package com.pooja.ai.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.pooja.ai.data.local.MemoryEntity
import com.pooja.ai.scanner.ScanFilter
import com.pooja.ai.ui.components.AiCoreOrb
import com.pooja.ai.ui.components.AiUiState
import com.pooja.ai.ui.components.AudioWaveform
import com.pooja.ai.ui.components.GlassCard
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
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Home", "Scan", "Voice", "Yaadein", "Chat")

    if (showSettings) {
        SettingsScreen(
            settingsViewModel = settingsViewModel,
            chatViewModel = chatViewModel,
            onBack = { showSettings = false }
        )
        return
    }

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
                            text = "POOJA AI",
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
                    2 -> VoiceAssistantScreen(compact = false, settingsViewModel = settingsViewModel)
                    3 -> YaadeinScreen()
                    4 -> ChatScreen(chatViewModel)
                }
            }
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
                text = "POOJA CORE • ${state.mode.name}",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 10.sp,
                letterSpacing = 1.4.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(if (compact) 240.dp else 272.dp)
                .clickable { startOrListen() }
        ) {
            AiCoreOrb(
                state = uiState,
                modifier = Modifier.fillMaxSize()
            )
            Icon(
                imageVector = when {
                    state.isPaused -> Icons.Default.MicOff
                    state.serviceActive && state.mode == AssistantMode.SPEAKING -> Icons.Default.GraphicEq
                    else -> Icons.Default.Mic
                },
                contentDescription = "Start Listening",
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(32.dp)
            )
        }

        AudioWaveform(
            state = uiState,
            modifier = Modifier.fillMaxWidth(0.9f),
            barCount = 30
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = state.statusText,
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
                state.mode == AssistantMode.WAKE_WORD -> "बस कहिए \"Hey POOJA\" या \"सुनो पूजा\" — फिर सीधे बोलिए।"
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
                    text = "पूजा",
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

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "मैं एक AI साथी हूँ, असली इंसान नहीं। हर जवाब और कार्रवाई की ज़िम्मेदारी जाँच-परखकर लें।",
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            fontSize = 9.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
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

    val memories = viewModel.memories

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
        Text(
            "यादें (Long-Term Memory / Yaadein)",
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "बोलकर या लिखकर कहिए 'याद रखो कि ...' — पूजा इसे सहेज लेगी और बातचीत में याद रखेगी।",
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
                    placeholder = { Text("विवरण जो पूजा को याद रखना चाहिए...") },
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

@Composable
fun ChatScreen(viewModel: ChatViewModel = viewModel()) {
    var textInput by remember { mutableStateOf("") }
    val messages = viewModel.messages.value
    val isLoading = viewModel.isLoading

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(8.dp)
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "नमस्ते! मैं पूजा हूँ। आज मैं आपकी क्या सहायता करूँ? यहाँ लिखकर भी बात कर सकते हैं — बातचीत और यादें सेव रहती हैं।",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            items(messages) { msg ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 280.dp)
                            .clip(
                                RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = if (msg.isUser) 16.dp else 4.dp,
                                    bottomEnd = if (msg.isUser) 4.dp else 16.dp
                                )
                            )
                            .background(
                                if (msg.isUser) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .padding(12.dp)
                    ) {
                        Text(
                            text = msg.text,
                            color = if (msg.isUser) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            if (isLoading) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("पूजा सोच रही है...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = textInput,
                onValueChange = { textInput = it },
                placeholder = { Text("पूजा से कुछ कहें...") },
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                shape = RoundedCornerShape(24.dp)
            )
            FloatingActionButton(
                onClick = {
                    if (textInput.isNotBlank()) {
                        viewModel.sendMessage(textInput)
                        textInput = ""
                    }
                },
                modifier = Modifier.size(56.dp),
                containerColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(Icons.Default.Send, contentDescription = "Send", tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}
