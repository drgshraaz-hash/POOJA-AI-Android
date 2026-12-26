package com.pooja.ai.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pooja.ai.assistant.AssistantLauncher
import com.pooja.ai.data.localai.LocalAiPolicy
import com.pooja.ai.data.localai.LocalAiStatus
import com.pooja.ai.data.localai.RecommendedLocalModel
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.AvatarQuality
import com.pooja.ai.data.settings.PersonaMode
import com.pooja.ai.data.settings.Personality
import com.pooja.ai.data.settings.SettingsRepository
import com.pooja.ai.data.voice.PoojaVoiceManager
import com.pooja.ai.data.voice.VoicePlaybackListener
import com.pooja.ai.ui.components.GlassCard
import com.pooja.ai.ui.components.isDarkPremiumTheme
import com.pooja.ai.ui.components.PremiumBackground
import com.pooja.ai.ui.theme.NeonBlue
import com.pooja.ai.ui.theme.NeonCyan
import com.pooja.ai.ui.theme.NeonGreen
import com.pooja.ai.viewmodel.ChatViewModel
import com.pooja.ai.viewmodel.ConnectionStatus
import com.pooja.ai.viewmodel.MemoryViewModel
import com.pooja.ai.viewmodel.ProviderUiState
import com.pooja.ai.viewmodel.SettingsViewModel
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settingsViewModel: SettingsViewModel,
    chatViewModel: ChatViewModel,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit = {},
    onOpenPrivacyCenter: () -> Unit = {}
) {
    val context = LocalContext.current
    val memoryViewModel: MemoryViewModel = viewModel()
    var personalityExpanded by remember { mutableStateOf(false) }
    var personaExpanded by remember { mutableStateOf(false) }
    var defaultModelExpanded by remember { mutableStateOf(false) }
    var voiceExpanded by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var localDownloadUrl by remember { mutableStateOf("") }
    var localDownloadSha by remember { mutableStateOf("") }

    val localModelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            settingsViewModel.importLocalModel(uri)
        }
    }

    var ttsReady by remember { mutableStateOf(false) }
    var testManager by remember { mutableStateOf<PoojaVoiceManager?>(null) }
    var availableVoices by remember { mutableStateOf<List<PoojaVoiceManager.VoiceOption>>(emptyList()) }
    var permissionTick by remember { mutableStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val micNow = isGranted(context, Manifest.permission.RECORD_AUDIO)
        feedback = when {
            result[Manifest.permission.RECORD_AUDIO] == true || micNow ->
                "Microphone अनुमति मिल गई। अब Home पर Assistant चालू करें।"
            result.isNotEmpty() -> "अनुमति स्थिति अपडेट हुई।"
            else -> ""
        }
        if (micNow && settingsViewModel.alwaysReadyMode && settingsViewModel.wakeWordEnabled) {
            AssistantLauncher.start(context)
        }
    }

    fun requestPermissions(vararg permissions: String) {
        try {
            permissionLauncher.launch(arrayOf(*permissions))
        } catch (e: Exception) {
            feedback = "Permission dialog नहीं खुल सका।"
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            permissionTick++
            settingsViewModel.refreshNetworkStatus()
            if (!settingsViewModel.localAiBusy) settingsViewModel.refreshLocalAiStatus()
        }
    }

    DisposableEffect(context) {
        lateinit var manager: PoojaVoiceManager
        manager = PoojaVoiceManager(context) { success ->
            if (success) {
                manager.configure(
                    settingsViewModel.voiceGender,
                    settingsViewModel.speechRate,
                    settingsViewModel.voicePitch,
                    settingsViewModel.voiceName
                )
                testManager = manager
                ttsReady = true
            } else {
                feedback = "TTS इंजन लोड नहीं हो सका — फोन की Text-to-Speech settings जाँचें।"
            }
        }
        manager.playbackListener = object : VoicePlaybackListener {
            override fun onSpeechStart(utteranceId: String, text: String) {
                feedback = "Voice Test चल रहा है..."
            }
            override fun onSpeechRange(utteranceId: String, start: Int, end: Int) {}
            override fun onSpeechDone(utteranceId: String) {
                feedback = "Voice Test पूरा हुआ।"
            }
            override fun onSpeechError(utteranceId: String) {
                feedback = "Voice Test विफल — TTS आवाज़ नहीं चल सकी। दूसरा voice चुनें या फोन की TTS settings जाँचें।"
            }
            override fun onSpeechStop(utteranceId: String?) {}
        }
        onDispose { manager.shutdown() }
    }

    LaunchedEffect(ttsReady, settingsViewModel.voiceGender) {
        if (ttsReady) {
            availableVoices = testManager?.availableVoices().orEmpty()
        }
    }

    BackHandler { onBack() }

    val activeProvider = settingsViewModel.activeProvider
    val activeState = settingsViewModel.stateFor(activeProvider)

    PremiumBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            SettingsTopBar(onBack = onBack)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // ---------------- API PROVIDER CARDS ----------------
                Text(
                    text = "API CONFIGURATION",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                )
                Text(
                    text = "Google Gemini, DeepSeek और Custom की Keys अलग-अलग सुरक्षित सेव होती हैं। DREAM Personal AI पूरी तरह फोन पर चलता है। Provider चुनें — गलत या नकली जवाब कभी नहीं।",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                AutoModeCard(
                    isActive = activeProvider == AiProvider.AUTO,
                    configuredProviders = AiProvider.apiProviders.filter {
                        settingsViewModel.isProviderConfigured(it)
                    },
                    onActivate = { settingsViewModel.activateProvider(AiProvider.AUTO) }
                )

                ProviderCard(
                    provider = AiProvider.GEMINI,
                    state = settingsViewModel.stateFor(AiProvider.GEMINI),
                    isActive = activeProvider == AiProvider.GEMINI,
                    onActivate = { settingsViewModel.activateProvider(AiProvider.GEMINI) },
                    onKeyChange = { settingsViewModel.updateApiKeyInput(AiProvider.GEMINI, it) },
                    onModelChange = { settingsViewModel.updateModel(AiProvider.GEMINI, it) },
                    onBaseUrlChange = {},
                    onSaveKey = { settingsViewModel.saveApiKey(AiProvider.GEMINI) },
                    onRemoveKey = { settingsViewModel.removeApiKey(AiProvider.GEMINI) },
                    onTestConnection = { settingsViewModel.testConnection(AiProvider.GEMINI) },
                    onFetchModels = { settingsViewModel.fetchGeminiModels() }
                )

                ProviderCard(
                    provider = AiProvider.DEEPSEEK,
                    state = settingsViewModel.stateFor(AiProvider.DEEPSEEK),
                    isActive = activeProvider == AiProvider.DEEPSEEK,
                    onActivate = { settingsViewModel.activateProvider(AiProvider.DEEPSEEK) },
                    onKeyChange = { settingsViewModel.updateApiKeyInput(AiProvider.DEEPSEEK, it) },
                    onModelChange = { settingsViewModel.updateModel(AiProvider.DEEPSEEK, it) },
                    onBaseUrlChange = {},
                    onSaveKey = { settingsViewModel.saveApiKey(AiProvider.DEEPSEEK) },
                    onRemoveKey = { settingsViewModel.removeApiKey(AiProvider.DEEPSEEK) },
                    onTestConnection = { settingsViewModel.testConnection(AiProvider.DEEPSEEK) },
                    onFetchModels = { settingsViewModel.fetchModels(AiProvider.DEEPSEEK) }
                )

                ProviderCard(
                    provider = AiProvider.CUSTOM,
                    state = settingsViewModel.stateFor(AiProvider.CUSTOM),
                    isActive = activeProvider == AiProvider.CUSTOM,
                    onActivate = { settingsViewModel.activateProvider(AiProvider.CUSTOM) },
                    onKeyChange = { settingsViewModel.updateApiKeyInput(AiProvider.CUSTOM, it) },
                    onModelChange = { settingsViewModel.updateModel(AiProvider.CUSTOM, it) },
                    onBaseUrlChange = { settingsViewModel.updateCustomBaseUrl(it) },
                    onSaveKey = { settingsViewModel.saveApiKey(AiProvider.CUSTOM) },
                    onRemoveKey = { settingsViewModel.removeApiKey(AiProvider.CUSTOM) },
                    onTestConnection = { settingsViewModel.testConnection(AiProvider.CUSTOM) },
                    onFetchModels = { settingsViewModel.fetchModels(AiProvider.CUSTOM) }
                )

                LocalAiCard(
                    status = settingsViewModel.localAiStatus,
                    isActive = activeProvider == AiProvider.LOCAL,
                    preferLocalAi = settingsViewModel.preferLocalAi,
                    localAiOnly = settingsViewModel.localAiOnly,
                    busy = settingsViewModel.localAiBusy,
                    progressLabel = settingsViewModel.localAiProgressLabel,
                    progressPercent = settingsViewModel.localAiProgressPercent,
                    feedback = settingsViewModel.localAiFeedback,
                    downloadUrl = localDownloadUrl,
                    downloadSha = localDownloadSha,
                    localTemperature = settingsViewModel.localTemperature,
                    localContextSize = settingsViewModel.localContextSize,
                    recommendedModels = settingsViewModel.recommendedLocalModels,
                    onDownloadUrlChange = { localDownloadUrl = it },
                    onDownloadShaChange = { localDownloadSha = it },
                    onTemperatureChange = { settingsViewModel.updateLocalTemperature(it) },
                    onContextSizeChange = { settingsViewModel.updateLocalContextSize(it) },
                    onPickRecommended = { rec ->
                        localDownloadUrl = rec.url
                        localDownloadSha = rec.sha256
                        feedback = "${rec.displayName} का URL/SHA भर दिया गया — अब Download Model दबाएँ (कोई auto-download नहीं होता)।"
                    },
                    onActivate = { settingsViewModel.activateProvider(AiProvider.LOCAL) },
                    onPreferLocal = { settingsViewModel.updatePreferLocalAi(it) },
                    onLocalOnly = {
                        settingsViewModel.updateLocalAiOnly(it)
                        feedback = if (it) "Local AI Only चालू — अब कोई cloud AI request नहीं भेजी जाएगी।" else "Local AI Only बंद।"
                    },
                    onImport = {
                        try {
                            localModelPicker.launch(arrayOf("application/octet-stream", "*/*"))
                        } catch (e: Exception) {
                            feedback = "File picker उपलब्ध नहीं है।"
                        }
                    },
                    onDownload = { settingsViewModel.downloadLocalModel(localDownloadUrl, localDownloadSha) },
                    onCancel = { settingsViewModel.cancelLocalAiTask() },
                    onDelete = { settingsViewModel.deleteLocalModel() },
                    onDeleteModel = { settingsViewModel.deleteLocalModel(it) },
                    onSwitchModel = { settingsViewModel.switchLocalModel(it) },
                    onRefresh = { settingsViewModel.refreshLocalAiStatus() }
                )

                // ---------------- VOICE SETTINGS ----------------
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsSectionTitle(
                        icon = Icons.Default.RecordVoiceOver,
                        title = "Voice Settings",
                        subtitle = "आवाज़, गति और Output"
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Voice Output",
                                color = MaterialTheme.colorScheme.onBackground,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (settingsViewModel.voiceOutputEnabled) {
                                    "AI जवाब बोलकर सुनाएगी"
                                } else {
                                    "सिर्फ टेक्स्ट जवाब"
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = settingsViewModel.voiceOutputEnabled,
                            onCheckedChange = { settingsViewModel.updateVoiceOutputEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Voice Type",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SelectablePill(
                            text = "Indian Female (Hindi)",
                            selected = settingsViewModel.voiceGender == SettingsRepository.VOICE_FEMALE,
                            onClick = { settingsViewModel.updateVoiceGender(SettingsRepository.VOICE_FEMALE) },
                            modifier = Modifier.weight(1.3f)
                        )
                        SelectablePill(
                            text = "Male",
                            selected = settingsViewModel.voiceGender == SettingsRepository.VOICE_MALE,
                            onClick = { settingsViewModel.updateVoiceGender(SettingsRepository.VOICE_MALE) },
                            modifier = Modifier.weight(0.7f)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Specific TTS Voice (optional)",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val selectedVoiceLabel = availableVoices
                        .firstOrNull { it.name == settingsViewModel.voiceName }
                        ?.label
                        ?: settingsViewModel.voiceName.ifBlank {
                            "Auto — Indian Female Hindi (अगर उपलब्ध हो)"
                        }
                    ExposedDropdownMenuBox(
                        expanded = voiceExpanded,
                        onExpandedChange = {
                            if (availableVoices.isNotEmpty()) voiceExpanded = !voiceExpanded
                            else feedback = "डिवाइस TTS से कोई Hindi/Indian voice नहीं मिली या इंजन लोड हो रहा है।"
                        }
                    ) {
                        OutlinedTextField(
                            value = selectedVoiceLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Installed Hindi / Indian Voice") },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = voiceExpanded)
                            },
                            modifier = Modifier
                                .menuAnchor()
                                .fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        )
                        ExposedDropdownMenu(
                            expanded = voiceExpanded,
                            onDismissRequest = { voiceExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = "Auto (Recommended)",
                                            fontWeight = if (settingsViewModel.voiceName.isBlank()) FontWeight.Bold else FontWeight.Normal
                                        )
                                        Text(
                                            text = "Indian Female Hindi चुनने की कोशिश; उपलब्ध न हो तो engine default",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 10.sp
                                        )
                                    }
                                },
                                onClick = {
                                    settingsViewModel.updateVoiceName("")
                                    testManager?.configure(
                                        settingsViewModel.voiceGender,
                                        settingsViewModel.speechRate,
                                        settingsViewModel.voicePitch,
                                        ""
                                    )
                                    voiceExpanded = false
                                    feedback = "Voice: Automatic (Indian Female Hindi)"
                                }
                            )
                            availableVoices.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = option.label,
                                            fontWeight = if (option.name == settingsViewModel.voiceName) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        settingsViewModel.updateVoiceName(option.name)
                                        testManager?.configure(
                                            settingsViewModel.voiceGender,
                                            settingsViewModel.speechRate,
                                            settingsViewModel.voicePitch,
                                            option.name
                                        )
                                        voiceExpanded = false
                                        feedback = "Voice चुनी गई: ${option.name} — Voice Test से सुनें"
                                    }
                                )
                            }
                        }
                    }
                    Text(
                        text = if (availableVoices.isEmpty()) {
                            "इंजन लोड होने पर फ़ोन की असली TTS voices यहाँ दिखेंगी।"
                        } else {
                            "ये voices आपके फ़ोन के TTS engine से हैं; Voice Test से असली आवाज़ जाँचें।"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Speech Speed: ${String.format("%.1f", settingsViewModel.speechRate)}x",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = settingsViewModel.speechRate,
                        onValueChange = { settingsViewModel.updateSpeechRate(it) },
                        valueRange = 0.5f..2.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        )
                    )

                    Text(
                        text = "Voice Pitch: ${String.format("%.1f", settingsViewModel.voicePitch)}",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = settingsViewModel.voicePitch,
                        onValueChange = { settingsViewModel.updateVoicePitch(it) },
                        valueRange = 0.6f..1.6f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        )
                    )

                    OutlinedButton(
                        onClick = {
                            testManager?.configure(
                                settingsViewModel.voiceGender,
                                settingsViewModel.speechRate,
                                settingsViewModel.voicePitch,
                                settingsViewModel.voiceName
                            )
                            testManager?.speak("नमस्ते! मैं DREAM AI हूँ। यह मेरी आवाज़ है।")
                        },
                        enabled = ttsReady,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(
                            Icons.Default.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (ttsReady) "Voice Test" else "Voice इंजन लोड हो रहा है...",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // ---------------- 3D AVATAR SETTINGS ----------------
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsSectionTitle(
                        icon = Icons.Default.ViewInAr,
                        title = "2D Avatar & Animation",
                        subtitle = "DREAM AI की 2D female अवतार — centralized state, real TTS lip-sync"
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Active Avatar: Layered 2D Female (in-house illustrated layers, Compose Canvas) — कोई WebView/WebGL ज़रूरी नहीं, हल्का और तेज़।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ToggleRow(
                        title = "Legacy 3D Avatar (Experimental Rollback)",
                        subtitle = "पुराना WebGL/GLB 3D अवतार केवल testing/rollback के लिए — default बंद। 2D अवतार पूरे ऐप में सक्रिय है।",
                        checked = settingsViewModel.avatar3DEnabled,
                        onCheckedChange = { settingsViewModel.updateAvatar3DEnabled(it) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Avatar Quality",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AvatarQuality.values().forEach { quality ->
                            SelectablePill(
                                text = quality.label,
                                selected = settingsViewModel.avatarQuality == quality,
                                onClick = { settingsViewModel.updateAvatarQuality(quality) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = settingsViewModel.avatarQuality.detail,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Animation Intensity: ${String.format(java.util.Locale.US, "%.1f", settingsViewModel.avatarAnimationIntensity)}x",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = settingsViewModel.avatarAnimationIntensity,
                        onValueChange = { settingsViewModel.updateAvatarAnimationIntensity(it) },
                        valueRange = SettingsRepository.MIN_AVATAR_INTENSITY..SettingsRepository.MAX_AVATAR_INTENSITY,
                        steps = 11,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        )
                    )
                    Text(
                        text = "कम = शांत और स्थिर, ज़्यादा = जीवंत हेड/बॉडी मूवमेंट (नेचुरल 1.0x)",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    ToggleRow(
                        title = "Voice Lip-Sync",
                        subtitle = "TTS चलने पर होंठ और जबड़ा आवाज़ के साथ चलें (real playback events + viseme)",
                        checked = settingsViewModel.avatarVoiceSyncEnabled,
                        onCheckedChange = { settingsViewModel.updateAvatarVoiceSyncEnabled(it) }
                    )
                    ToggleRow(
                        title = "Background Effects",
                        subtitle = "एनिमेटेड नीली-सफ़ेद रोशनी और हल्के कण",
                        checked = settingsViewModel.avatarBackgroundFxEnabled,
                        onCheckedChange = { settingsViewModel.updateAvatarBackgroundFxEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "2D अवतार ऐप में ही बना है (कोई इंटरनेट/Live2D SDK नहीं चाहिए)। Lip-sync असली TTS आवाज़ की PCM amplitude और playback events पर चलता है; पलक, सांस, सिर/शरीर हलचल और expressions centralized Avatar2DStateController से चलते हैं। Legacy 3D रेंडरर rollback के लिए सुरक्षित है; Live2D Cubism SDK/licensed model उपलब्ध न होने के कारण bundled नहीं है।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }

                // ---------------- ASSISTANT / HANDS-FREE SETTINGS ----------------
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsSectionTitle(
                        icon = Icons.Default.Mic,
                        title = "Assistant & Wake Word",
                        subtitle = "Hands-free, Continuous Conversation, Barge-in"
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    ToggleRow(
                        title = "Wake Word",
                        subtitle = "\"Hey DREAM\" / \"सुनो ड्रीम\" बोलने पर अपने-आप सुनना शुरू करें (पुराने wake phrases upgrade compatibility के लिए चालू रहेंगे)",
                        checked = settingsViewModel.wakeWordEnabled,
                        onCheckedChange = { settingsViewModel.updateWakeWordEnabled(it) }
                    )
                    ToggleRow(
                        title = "Always Ready",
                        subtitle = "Assistant चालू रहने पर बैकग्राउंड में तैयार रहे (reboot के बाद OS अनुमति दे तो)",
                        checked = settingsViewModel.alwaysReadyMode,
                        onCheckedChange = { settingsViewModel.updateAlwaysReadyMode(it) }
                    )
                    ToggleRow(
                        title = "Continuous Conversation",
                        subtitle = "जवाब के बाद Wake Word दोबारा बोले बिना सीधे बात जारी रखें",
                        checked = settingsViewModel.continuousConversation,
                        onCheckedChange = { settingsViewModel.updateContinuousConversation(it) }
                    )
                    ToggleRow(
                        title = "Barge-in (बीच में रोकना)",
                        subtitle = "DREAM AI बोलते समय आप बोलें तो आवाज़ रुक जाए (डिवाइस के echo-cancellation पर निर्भर)",
                        checked = settingsViewModel.bargeInEnabled,
                        onCheckedChange = { settingsViewModel.updateBargeInEnabled(it) }
                    )
                    ToggleRow(
                        title = "Offline Speech Preferred",
                        subtitle = "जहाँ उपलब्ध हो, Android On-device Speech Recognition (ऑफलाइन) पहले इस्तेमाल करें",
                        checked = settingsViewModel.offlineSpeechPreferred,
                        onCheckedChange = { settingsViewModel.updateOfflineSpeechPreferred(it) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Offline Speech Model: यह ऐप Android के On-device Speech Recognizer (API 31+) और EXTRA_PREFER_OFFLINE का उपयोग करता है। भरोसेमंद ऑफलाइन पहचान के लिए फोन की Settings > Google > Voice & Input / Speech में Hindi offline speech model डाउनलोड करें।\n\nOffline AI Model: Real llama.cpp native engine (libdream_llama.so, arm64-v8a) इस APK में bundled है, लेकिन बड़ी GGUF model फ़ाइल APK में नहीं रखी जाती। Settings → DREAM Personal AI में अपनी पसंद की compatible GGUF model import करें या recommended model manually download करें (कोई auto-download नहीं)। Model तैयार होने पर LOCAL / Auto-local / Local AI Only बिना internet असली on-device जवाब देते हैं; model न होने पर साफ़ कारण बताया जाता है — कोई नकली/गढ़ा हुआ जवाब नहीं।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                }

                // ---------------- PHONE CONTROLS ----------------
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsSectionTitle(
                        icon = Icons.Default.Call,
                        title = "Phone Controls",
                        subtitle = "Direct Call Mode और contacts/phone सुरक्षा"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ToggleRow(
                        title = "Direct Call Mode",
                        subtitle = "ON होने पर एक ही unambiguous contact/नंबर वाली कॉल सीधे लगेगी (बिना दोबारा confirm)। Duplicate नाम/नंबर, memory-sourced नंबर, emergency नंबर और SMS/WhatsApp हमेशा confirm या refuse रहेंगे।",
                        checked = settingsViewModel.directCallEnabled,
                        onCheckedChange = { settingsViewModel.updateDirectCallEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "CALL_PHONE अनुमति न होने पर पहले contextual rationale दिखेगा; denial पर Dialer खुलेगा — ऐप कभी झूठा दावा नहीं करता कि कॉल लग गया। Emergency numbers (100/101/102/108/112 आदि) कभी auto-call नहीं होंगे।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }

                // ---------------- PERMISSIONS & PRIVACY ----------------
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsSectionTitle(
                        icon = Icons.Default.Shield,
                        title = "Permissions & Privacy",
                        subtitle = "हर अनुमति आपकी मर्ज़ी से — बिना बताए माइक कभी नहीं"
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    val tick = permissionTick
                    val micGranted = remember(tick) { isGranted(context, Manifest.permission.RECORD_AUDIO) }
                    val notifGranted = remember(tick) {
                        Build.VERSION.SDK_INT < 33 || isGranted(context, Manifest.permission.POST_NOTIFICATIONS)
                    }
                    val contactsGranted = remember(tick) { isGranted(context, Manifest.permission.READ_CONTACTS) }
                    val callGranted = remember(tick) { isGranted(context, Manifest.permission.CALL_PHONE) }
                    val smsGranted = remember(tick) { isGranted(context, Manifest.permission.SEND_SMS) }
                    val mediaPermission = if (Build.VERSION.SDK_INT >= 33) {
                        Manifest.permission.READ_MEDIA_AUDIO
                    } else {
                        Manifest.permission.READ_EXTERNAL_STORAGE
                    }
                    val mediaGranted = remember(tick) { isGranted(context, mediaPermission) }
                    val cameraGranted = remember(tick) { isGranted(context, Manifest.permission.CAMERA) }
                    val locationGranted = remember(tick) {
                        isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
                            isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
                    }
                    val writeSettingsGranted = remember(tick) { Settings.System.canWrite(context) }
                    val batteryExempt = remember(tick) { isIgnoringBatteryOptimizations(context) }

                    PermissionRow(
                        title = "Microphone",
                        description = "Wake Word, Voice Commands और Voice Chat के लिए ज़रूरी",
                        granted = micGranted,
                        onRequest = {
                            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
                            requestPermissions(*perms.toTypedArray())
                        }
                    )
                    PermissionRow(
                        title = "Notifications",
                        description = "Listening स्थिति और Pause/Listen/Stop बटन दिखाने के लिए (Android 13+)",
                        granted = notifGranted,
                        onRequest = { requestPermissions(Manifest.permission.POST_NOTIFICATIONS) }
                    )
                    PermissionRow(
                        title = "Contacts",
                        description = "नाम बोलकर Call / SMS / WhatsApp के लिए नंबर खोजने हेतु",
                        granted = contactsGranted,
                        onRequest = { requestPermissions(Manifest.permission.READ_CONTACTS) }
                    )
                    PermissionRow(
                        title = "Phone (Call)",
                        description = "Confirm के बाद सीधे कॉल लगाने के लिए; बिना अनुमति Dialer खुलता है",
                        granted = callGranted,
                        onRequest = { requestPermissions(Manifest.permission.CALL_PHONE) }
                    )
                    PermissionRow(
                        title = "SMS",
                        description = "Confirm के बाद सीधे SMS भेजने के लिए; बिना अनुमति SMS app में draft खुलता है",
                        granted = smsGranted,
                        onRequest = { requestPermissions(Manifest.permission.SEND_SMS) }
                    )
                    PermissionRow(
                        title = "Music / Audio",
                        description = "फोन के local गाने खोजने और चलाने के लिए",
                        granted = mediaGranted,
                        onRequest = { requestPermissions(mediaPermission) }
                    )
                    PermissionRow(
                        title = "Camera",
                        description = "Camera app खोलने और फोटो खींचने के लिए (आपकी अनुमति से)",
                        granted = cameraGranted,
                        onRequest = { requestPermissions(Manifest.permission.CAMERA) }
                    )
                    PermissionRow(
                        title = "Location",
                        description = "मौसम आपकी जगह के अनुसार बताने के लिए (नहीं देने पर दिल्ली डिफ़ॉल्ट)",
                        granted = locationGranted,
                        onRequest = {
                            requestPermissions(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        }
                    )
                    PermissionRow(
                        title = "Modify system settings (Brightness)",
                        description = "Brightness बदलने के लिए — Settings पेज खुलेगा, वहाँ DREAM AI को Allow करें",
                        granted = writeSettingsGranted,
                        requestLabel = "खोलें",
                        onRequest = { openWriteSettings(context) { feedback = it } }
                    )
                    PermissionRow(
                        title = "Battery Optimization से छूट",
                        description = "Always Ready / Wake Word बैकग्राउंड में टिका रहे — अनुशंसित, आपकी अनुमति से",
                        granted = batteryExempt,
                        requestLabel = "गाइड खोलें",
                        onRequest = { openBatterySettings(context) { feedback = it } }
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "ज़रूरी नोट: Android 14+ पर OS कभी-कभी बैकग्राउंड/reboot से Microphone Foreground Service शुरू नहीं करने देता — उस स्थिति में ऐप खोलते ही Assistant शुरू हो जाता है। Listening हमेशा Notification और स्क्रीन पर दिखता है; Pause और Stop हमेशा उपलब्ध हैं।\n\nPrivacy: API Keys फोन के Keystore में एन्क्रिप्ट होकर रहती हैं और GitHub/डेवलपर को कभी नहीं भेजी जातीं। Calls / SMS / WhatsApp भेजने और यादें/चैट/नोट्स मिटाने से पहले हमेशा Confirm पूछा जाता है। Contacts, Location और Media डेटा सिर्फ़ आपके कमांड पूरे करने के लिए फोन पर ही इस्तेमाल होता है। Chat, memories और notes फ़ोन की local database में रहते हैं; आपकी चुनी हुई Image/PDF attachments जाँचने के लिए केवल उसी AI provider (Gemini) को भेजी जातीं हैं जिसे आप इंटरनेट चालू रखकर चुनते हैं।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onOpenPrivacyCenter,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open Privacy & Permissions Center", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "AI पहचान, सुरक्षा और शर्तें (About / Privacy / Terms)",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "DREAM AI एक AI सॉफ़्टवेयर साथी है — असली इंसान, डॉक्टर, वकील या वित्तीय सलाहकार नहीं। इसके जवाब AI मॉडल (Gemini, DeepSeek या आपका Custom API) से आते हैं और गलत, अधूरे या पुराने हो सकते हैं; स्वास्थ्य, कानून, पैसों, सुरक्षा या ज़रूरी फ़ैसलों से पहले उत्तर और कार्रवाई को स्वतंत्र रूप से जाँच-परख लें।\n\nSafety: बिना confirmation कोई Call, SMS, WhatsApp, settings बदलाव या data delete नहीं होता। Microphone सिर्फ Assistant चालू होने पर और सिर्फ आपकी अनुमति से सुनता है; Status स्क्रीन पर और Notification में हमेशा दिखता है।\n\nTerms: DREAM AI का उपयोग अपनी ज़िम्मेदारी और लागू कानूनों के अनुसार करें। गैर-कानूनी, हानिकारक या दूसरों की निजता भंग करने वाले कामों के लिए इसका उपयोग न करें। Gemini/DeepSeek/Custom provider की अपनी शर्तें लागू होती हैं। ऐप बिना किसी वारंटी के 'जैसा है' उपलब्ध है।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }

                // ---------------- ADDITIONAL SETTINGS ----------------
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsSectionTitle(
                        icon = Icons.Default.Build,
                        title = "Additional Settings",
                        subtitle = "Theme, Personality, Chat और Memory"
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Theme",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemePill(
                            text = "Light Mode",
                            icon = Icons.Default.LightMode,
                            selected = settingsViewModel.themeMode == SettingsRepository.THEME_LIGHT,
                            onClick = { settingsViewModel.updateThemeMode(SettingsRepository.THEME_LIGHT) },
                            modifier = Modifier.weight(1f)
                        )
                        ThemePill(
                            text = "Dark Mode",
                            icon = Icons.Default.DarkMode,
                            selected = settingsViewModel.themeMode == SettingsRepository.THEME_DARK,
                            onClick = { settingsViewModel.updateThemeMode(SettingsRepository.THEME_DARK) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "चुनी गई Theme ऐप बंद करके दोबारा खोलने पर भी सुरक्षित रहती है।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    ExposedDropdownMenuBox(
                        expanded = personalityExpanded,
                        onExpandedChange = { personalityExpanded = !personalityExpanded }
                    ) {
                        OutlinedTextField(
                            value = settingsViewModel.personality.title,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("AI Personality") },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = personalityExpanded)
                            },
                            modifier = Modifier
                                .menuAnchor()
                                .fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        )
                        ExposedDropdownMenu(
                            expanded = personalityExpanded,
                            onDismissRequest = { personalityExpanded = false }
                        ) {
                            Personality.values().forEach { item ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = item.title,
                                                fontWeight = if (item == settingsViewModel.personality) FontWeight.Bold else FontWeight.Normal
                                            )
                                            Text(
                                                text = item.shortDescription,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 10.sp
                                            )
                                        }
                                    },
                                    onClick = {
                                        settingsViewModel.updatePersonality(item)
                                        personalityExpanded = false
                                        feedback = "AI Personality बदल गई: ${item.title}"
                                    }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isDarkPremiumTheme()) NeonGreen else Color(0xFF0B8F63))
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Active Personality: ${settingsViewModel.personality.title}",
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = settingsViewModel.personality.shortDescription,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Conversation Persona (Adaptive Tone)",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    ExposedDropdownMenuBox(
                        expanded = personaExpanded,
                        onExpandedChange = { personaExpanded = !personaExpanded }
                    ) {
                        OutlinedTextField(
                            value = settingsViewModel.personaMode.title,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Persona Mode") },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = personaExpanded)
                            },
                            modifier = Modifier
                                .menuAnchor()
                                .fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        )
                        ExposedDropdownMenu(
                            expanded = personaExpanded,
                            onDismissRequest = { personaExpanded = false }
                        ) {
                            PersonaMode.values().forEach { item ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = item.title,
                                                fontWeight = if (item == settingsViewModel.personaMode) FontWeight.Bold else FontWeight.Normal
                                            )
                                            Text(
                                                text = item.shortDescription,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 10.sp
                                            )
                                        }
                                    },
                                    onClick = {
                                        settingsViewModel.updatePersonaMode(item)
                                        personaExpanded = false
                                        feedback = "Conversation Persona: ${item.title}"
                                    }
                                )
                            }
                        }
                    }
                    Text(
                        text = settingsViewModel.personaMode.shortDescription,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                    Text(
                        text = "गंभीर, पेशेवर या भावनात्मक रूप से संवेदनशील बातचीत में रोमांस/फ्लर्ट अपने-आप बंद हो जाते हैं — भले कोई Persona चुना हो।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (settingsViewModel.networkOnline) NeonGreen else Color(0xFFFFC857))
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (settingsViewModel.networkOnline) {
                                "Network Mode: Online — Gemini/DeepSeek AI सक्रिय, Offline Phone Commands भी उपलब्ध"
                            } else {
                                "Network Mode: Offline — Phone Commands सक्रिय, Online AI अनुपलब्ध"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    }

                    Text(
                        text = "Active Provider: ${activeProvider.label}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    if (activeProvider == AiProvider.AUTO) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Auto Mode: Gemini → DeepSeek → Custom के क्रम में जो Provider configured और उपलब्ध हो, उसी से जवाब देगी और असली Provider का नाम जवाब के नीचे दिखाएगी।",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        }
                    } else if (activeProvider == AiProvider.CUSTOM) {
                        OutlinedTextField(
                            value = activeState.model,
                            onValueChange = { settingsViewModel.updateModel(AiProvider.CUSTOM, it) },
                            label = { Text("Default AI Model") },
                            placeholder = { Text("gpt-4o-mini") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        )
                    } else {
                        ExposedDropdownMenuBox(
                            expanded = defaultModelExpanded,
                            onExpandedChange = { defaultModelExpanded = !defaultModelExpanded }
                        ) {
                            OutlinedTextField(
                                value = activeState.model,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Default AI Model") },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = defaultModelExpanded)
                                },
                                modifier = Modifier
                                    .menuAnchor()
                                    .fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            )
                            ExposedDropdownMenu(
                                expanded = defaultModelExpanded,
                                onDismissRequest = { defaultModelExpanded = false }
                            ) {
                                activeState.availableModels.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option) },
                                        onClick = {
                                            settingsViewModel.updateModel(activeProvider, option)
                                            defaultModelExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    ToggleRow(
                        title = "Web Search (ताज़ा जानकारी)",
                        subtitle = "समाचार, मौसम, कीमत जैसे सवालों पर इंटरनेट से ताज़ा परिणाम लेकर AI को दिए जाएँगे",
                        checked = settingsViewModel.webSearchEnabled,
                        onCheckedChange = {
                            settingsViewModel.updateWebSearchEnabled(it)
                            feedback = if (it) "Web Search चालू है।" else "Web Search बंद है।"
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = {
                            chatViewModel.clearHistory()
                            feedback = "चैट इतिहास साफ़ हो गया।"
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Clear Chat History", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Memory Settings",
                                color = MaterialTheme.colorScheme.onBackground,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${memoryViewModel.memories.size} यादें सेव हैं",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                memoryViewModel.clearAllMemories()
                                feedback = "सभी यादें साफ़ हो गईं।"
                            },
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text("Clear Memories", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // ---------------- INTERNAL DIAGNOSTICS ----------------
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsSectionTitle(
                        icon = Icons.Default.BugReport,
                        title = "Internal Diagnostics",
                        subtitle = "WebView, WebGL, GLB, JS bridge, SpeechRecognizer, TTS और Lip-sync की असली स्थिति"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onOpenDiagnostics,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open Diagnostics", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "यह स्क्रीन केवल असली runtime values और errors दिखाती है — कोई नकली success status नहीं।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                }

                // ---------------- APP INFO ----------------
                GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "DREAM AI",
                                color = MaterialTheme.colorScheme.onBackground,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            val versionName = remember {
                                try {
                                    context.packageManager
                                        .getPackageInfo(context.packageName, 0)
                                        .versionName ?: "5.3.0"
                                } catch (e: Exception) {
                                    "5.3.0"
                                }
                            }
                            Text(
                                text = "Version $versionName • Premium AI Companion",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "DREAM AI एक AI सॉफ़्टवेयर साथी है, असली इंसान नहीं। ज़रूरी जानकारी और कार्रवाई जाँच-परखकर लें।",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                lineHeight = 13.sp
                            )
                        }
                    }
                }

                if (feedback.isNotBlank()) {
                    Text(
                        text = feedback,
                        color = if (isDarkPremiumTheme()) NeonGreen else Color(0xFF0B8F63),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SettingsTopBar(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), CircleShape)
        ) {
            Icon(
                Icons.Default.ArrowBack,
                contentDescription = "Back",
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column {
            Text(
                text = "SETTINGS",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 2.sp
            )
            Text(
                text = "DREAM AI कॉन्फ़िगरेशन",
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun AutoModeCard(
    isActive: Boolean,
    configuredProviders: List<AiProvider>,
    onActivate: () -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = AiProvider.AUTO.label,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "DREAM Personal AI (prefer) → Gemini → DeepSeek → Custom",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isActive) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                        .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "ACTIVE",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
            } else {
                TextButton(
                    onClick = onActivate,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Use This",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = if (configuredProviders.isEmpty()) {
                "अभी कोई cloud Provider configured नहीं है। नीचे Gemini/DeepSeek Key सेव करें, या DREAM Personal AI model install करें; Auto Mode तभी काम करेगा।"
            } else {
                "Configured: " + configuredProviders.joinToString(", ") { it.label } +
                    " — Auto Mode हर बार असली इस्तेमाल हुए Provider का नाम जवाब के साथ दिखाएगी।"
            },
            color = if (configuredProviders.isEmpty()) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderCard(
    provider: AiProvider,
    state: ProviderUiState,
    isActive: Boolean,
    onActivate: () -> Unit,
    onKeyChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onSaveKey: () -> Unit,
    onRemoveKey: () -> Unit,
    onTestConnection: () -> Unit,
    onFetchModels: (() -> Unit)?
) {
    var showKey by remember(provider) { mutableStateOf(false) }
    var modelExpanded by remember(provider) { mutableStateOf(false) }

    val statusColor = when (state.connectionStatus) {
        ConnectionStatus.CONNECTED -> if (isDarkPremiumTheme()) NeonGreen else Color(0xFF0B8F63)
        ConnectionStatus.ERROR -> MaterialTheme.colorScheme.error
        ConnectionStatus.TESTING -> if (isDarkPremiumTheme()) Color(0xFFFFC857) else Color(0xFFB7791F)
        ConnectionStatus.NOT_CONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusLabel = when (state.connectionStatus) {
        ConnectionStatus.CONNECTED -> "Connected"
        ConnectionStatus.ERROR -> "Error"
        ConnectionStatus.TESTING -> "Testing..."
        ConnectionStatus.NOT_CONNECTED -> "Not Connected"
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when (provider) {
                        AiProvider.AUTO -> Icons.Default.AutoAwesome
                        AiProvider.GEMINI -> Icons.Default.AutoAwesome
                        AiProvider.DEEPSEEK -> Icons.Default.Psychology
                        AiProvider.CUSTOM -> Icons.Default.Tune
                        AiProvider.LOCAL -> Icons.Default.Memory
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = provider.label,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when (provider) {
                        AiProvider.AUTO -> "Smart routing"
                        AiProvider.GEMINI -> "https://generativelanguage.googleapis.com"
                        AiProvider.DEEPSEEK -> "https://api.deepseek.com"
                        AiProvider.CUSTOM -> "OpenAI-compatible endpoint"
                        AiProvider.LOCAL -> "On-device GGUF model"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isActive) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(50)
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "ACTIVE",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
            } else {
                TextButton(
                    onClick = onActivate,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Use This",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = statusLabel,
                    color = statusColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (state.statusMessage.isNotBlank()) {
                    Text(
                        text = state.statusMessage,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 4
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (provider == AiProvider.CUSTOM) {
            OutlinedTextField(
                value = state.customBaseUrl,
                onValueChange = onBaseUrlChange,
                label = { Text("API Base URL") },
                placeholder = { Text("https://api.openai.com/v1") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
        }

        OutlinedTextField(
            value = state.apiKey,
            onValueChange = onKeyChange,
            label = { Text("API Key") },
            placeholder = { Text("API Key यहाँ डालें") },
            singleLine = true,
            visualTransformation = if (showKey) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (showKey) "Hide API Key" else "Show API Key",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))

        if (provider == AiProvider.CUSTOM) {
            OutlinedTextField(
                value = state.model,
                onValueChange = onModelChange,
                label = { Text("API Model") },
                placeholder = { Text("gpt-4o-mini") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
        } else {
            ExposedDropdownMenuBox(
                expanded = modelExpanded,
                onExpandedChange = { modelExpanded = !modelExpanded }
            ) {
                OutlinedTextField(
                    value = state.model,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("API Model") },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelExpanded)
                    },
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )
                ExposedDropdownMenu(
                    expanded = modelExpanded,
                    onDismissRequest = { modelExpanded = false }
                ) {
                    state.availableModels.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option) },
                            onClick = {
                                onModelChange(option)
                                modelExpanded = false
                            }
                        )
                    }
                }
            }
        }

        if (onFetchModels != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "${provider.label} की उपलब्ध Models आपकी API Key से सीधे API द्वारा लाई जा सकती हैं।",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(
                onClick = onFetchModels,
                enabled = !state.isFetchingModels,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
            ) {
                if (state.isFetchingModels) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (state.isFetchingModels) "Models लोड हो रहे हैं..." else "${provider.label} Models API से लाएँ",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else if (provider == AiProvider.DEEPSEEK) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "DeepSeek आधिकारिक Model IDs — deepseek-flash (DeepSeek V4.1 Flash) और deepseek-v4-pro।",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onSaveKey,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text("Save API Key", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = onTestConnection,
                enabled = !state.isTesting,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.primary
                )
            ) {
                if (state.isTesting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Text("Test Connection", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        TextButton(
            onClick = onRemoveKey,
            modifier = Modifier.align(Alignment.End)
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                "API Key हटाएँ",
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun LocalAiCard(
    status: LocalAiStatus?,
    isActive: Boolean,
    preferLocalAi: Boolean,
    localAiOnly: Boolean,
    busy: Boolean,
    progressLabel: String,
    progressPercent: Int?,
    feedback: String,
    downloadUrl: String,
    downloadSha: String,
    localTemperature: Float,
    localContextSize: Int,
    recommendedModels: List<RecommendedLocalModel>,
    onDownloadUrlChange: (String) -> Unit,
    onDownloadShaChange: (String) -> Unit,
    onTemperatureChange: (Float) -> Unit,
    onContextSizeChange: (Int) -> Unit,
    onPickRecommended: (RecommendedLocalModel) -> Unit,
    onActivate: () -> Unit,
    onPreferLocal: (Boolean) -> Unit,
    onLocalOnly: (Boolean) -> Unit,
    onImport: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onSwitchModel: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val ready = status?.ready == true
    val accent = if (ready) (if (isDarkPremiumTheme()) NeonGreen else Color(0xFF0B8F63)) else MaterialTheme.colorScheme.primary
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = AiProvider.LOCAL.label,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "On-device GGUF model • no cloud API key",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            }
            if (isActive) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                        .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "ACTIVE",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
            } else {
                TextButton(onClick = onActivate, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                    Text("Use This", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (ready) "Ready (on-device)" else "Not Ready",
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = status?.statusText ?: "Status लोड हो रहा है…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
                status?.blockingReason?.takeIf { it.isNotBlank() }?.let { reason ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = reason,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh local AI status", tint = MaterialTheme.colorScheme.primary)
            }
        }

        val models = status?.models.orEmpty()
        if (models.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Installed GGUF Models (${models.size})",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            models.forEach { model ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = model.displayName + if (model.active) " • Active" else "",
                            color = if (model.active) accent else MaterialTheme.colorScheme.onBackground,
                            fontSize = 11.sp,
                            fontWeight = if (model.active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = LocalAiPolicy.formatBytes(model.sizeBytes) +
                                if (model.valid) " • GGUF valid" else " • ${model.validationError ?: "invalid"}",
                            color = if (model.valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            fontSize = 9.sp
                        )
                    }
                    if (!model.active) {
                        TextButton(
                            onClick = { onSwitchModel(model.id) },
                            enabled = !busy && model.valid,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text("Use", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(
                        onClick = { onDeleteModel(model.id) },
                        enabled = !busy,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete ${model.displayName}",
                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Local Inference Settings",
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Temperature: ${"%.2f".format(localTemperature)} (0 = सटीक, ज़्यादा = रचनात्मक)",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp
        )
        Slider(
            value = localTemperature,
            onValueChange = onTemperatureChange,
            valueRange = 0f..1.5f,
            steps = 14,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = "Context Length (tokens)",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(1024, 2048, 4096).forEach { size ->
                SelectablePill(
                    text = "$size",
                    selected = localContextSize == size,
                    onClick = { onContextSizeChange(size) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        ToggleRow(
            title = "Auto Mode में Local पहले",
            subtitle = "Auto चुनने पर तैयार DREAM Personal AI model पहले आज़माया जाएगा; न होने पर configured cloud provider",
            checked = preferLocalAi,
            onCheckedChange = onPreferLocal
        )
        ToggleRow(
            title = "Local AI Only (Privacy Lock)",
            subtitle = "ON होने पर कोई भी cloud AI/Web Search नहीं भेजा जाएगा — सिर्फ़ on-device model, वरना साफ़ error (नकली जवाब नहीं)",
            checked = localAiOnly,
            onCheckedChange = onLocalOnly
        )

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "GGUF Model Import / Download (llama.cpp compatible)",
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onImport,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50)
            ) {
                Text("GGUF Import", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onDelete,
                enabled = !busy && (status?.modelPresent == true),
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) {
                Text("Model Delete", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Recommended GGUF Models (manual download only — कोई auto-download नहीं)",
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(4.dp))
        recommendedModels.forEach { model ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .clickable(enabled = !busy) { onPickRecommended(model) }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "${model.displayName} • ${model.quant}",
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = model.note,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp,
                    lineHeight = 12.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = downloadUrl,
            onValueChange = onDownloadUrlChange,
            label = { Text("Model Download URL (http/https)") },
            placeholder = { Text("https://.../model.gguf") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = downloadSha,
            onValueChange = onDownloadShaChange,
            label = { Text("SHA-256 (optional, 64 hex)") },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onDownload,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text("Download Model", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            if (busy) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Cancel", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (busy) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = progressPercent?.let { it / 100f } ?: 0f,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = progressLabel.ifBlank { "Local model task चल रहा है…" },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            )
        }
        if (feedback.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = feedback,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Model फ़ाइल सिर्फ़ ऐप की private storage में रहती है। GGUF magic, size (1 MB–8 GB), SHA-256 (दिए हो तो), खाली RAM (model + ~20% + 384 MB headroom) और storage (+256 MB headroom) असली device values से जाँचे जाते हैं। Real llama.cpp engine (libdream_llama.so, arm64-v8a) इस APK में bundled है; generation background thread पर चलती है, tokens stream होते हैं और Stop पर native inference रद्द होती है।",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            lineHeight = 14.sp
        )
    }
}

@Composable
private fun SettingsSectionTitle(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun ThemePill(
    text: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                shape
            )
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

@Composable
private fun SelectablePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                }
            )
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                shape
            )
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

private fun isGranted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    return try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    } catch (e: Exception) {
        false
    }
}

private fun openWriteSettings(context: Context, onMessage: (String) -> Unit) {
    try {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        )
    } catch (e: Exception) {
        onMessage("System settings पेज नहीं खुल सका।")
    }
}

private fun openBatterySettings(context: Context, onMessage: (String) -> Unit) {
    try {
        if (isIgnoringBatteryOptimizations(context)) {
            onMessage("बैटरी अनुकूलन से छूट पहले से है।")
            return
        }
        context.startActivity(
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            )
        )
    } catch (e: Exception) {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e2: Exception) {
            onMessage("Battery optimization सेटिंग पेज नहीं खुल सका।")
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        )
    }
}

@Composable
private fun PermissionRow(
    title: String,
    description: String,
    granted: Boolean,
    onRequest: () -> Unit,
    requestLabel: String = "Allow करें"
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(
                    if (granted) {
                        if (isDarkPremiumTheme()) NeonGreen else Color(0xFF0B8F63)
                    } else {
                        Color(0xFFFFC857)
                    }
                )
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        if (granted) {
            Text(
                text = "Allowed",
                color = if (isDarkPremiumTheme()) NeonGreen else Color(0xFF0B8F63),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        } else {
            OutlinedButton(
                onClick = onRequest,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
            ) {
                Text(requestLabel, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
