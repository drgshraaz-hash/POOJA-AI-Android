package com.pooja.ai.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.Personality
import com.pooja.ai.data.settings.SettingsRepository
import com.pooja.ai.data.voice.PoojaVoiceManager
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settingsViewModel: SettingsViewModel,
    chatViewModel: ChatViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val memoryViewModel: MemoryViewModel = viewModel()
    var personalityExpanded by remember { mutableStateOf(false) }
    var defaultModelExpanded by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }

    var ttsReady by remember { mutableStateOf(false) }
    var testManager by remember { mutableStateOf<PoojaVoiceManager?>(null) }

    DisposableEffect(context) {
        lateinit var manager: PoojaVoiceManager
        manager = PoojaVoiceManager(context) { success ->
            if (success) {
                manager.configure(settingsViewModel.voiceGender, settingsViewModel.speechRate)
                testManager = manager
                ttsReady = true
            }
        }
        onDispose { manager.shutdown() }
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
                    text = "Google Gemini और DeepSeek की Keys अलग-अलग सुरक्षित सेव होती हैं। जिस Provider को Active करेंगे, उसी से AI जवाब देगा।",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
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
                    onFetchModels = null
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
                    onFetchModels = null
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

                    OutlinedButton(
                        onClick = {
                            testManager?.configure(
                                settingsViewModel.voiceGender,
                                settingsViewModel.speechRate
                            )
                            testManager?.speak("नमस्ते! मैं पूजा हूँ। यह मेरी आवाज़ है।")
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
                        SelectablePill(
                            text = "Midnight",
                            selected = settingsViewModel.themeMode == SettingsRepository.THEME_DARK,
                            onClick = { settingsViewModel.updateThemeMode(SettingsRepository.THEME_DARK) },
                            modifier = Modifier.weight(1f)
                        )
                        SelectablePill(
                            text = "Light",
                            selected = settingsViewModel.themeMode == SettingsRepository.THEME_LIGHT,
                            onClick = { settingsViewModel.updateThemeMode(SettingsRepository.THEME_LIGHT) },
                            modifier = Modifier.weight(1f)
                        )
                        SelectablePill(
                            text = "System",
                            selected = settingsViewModel.themeMode == SettingsRepository.THEME_SYSTEM,
                            onClick = { settingsViewModel.updateThemeMode(SettingsRepository.THEME_SYSTEM) },
                            modifier = Modifier.weight(1f)
                        )
                    }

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
                                    text = { Text(item.title) },
                                    onClick = {
                                        settingsViewModel.updatePersonality(item)
                                        personalityExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Active Provider: ${activeProvider.label}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    if (activeProvider == AiProvider.CUSTOM) {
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

                    Spacer(modifier = Modifier.height(14.dp))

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
                                text = "POOJA AI",
                                color = MaterialTheme.colorScheme.onBackground,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            val versionName = remember {
                                try {
                                    context.packageManager
                                        .getPackageInfo(context.packageName, 0)
                                        .versionName ?: "2.2.0"
                                } catch (e: Exception) {
                                    "2.2.0"
                                }
                            }
                            Text(
                                text = "Version $versionName • Premium AI Assistant",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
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
                text = "POOJA AI कॉन्फ़िगरेशन",
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                fontSize = 11.sp
            )
        }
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
                        AiProvider.GEMINI -> Icons.Default.AutoAwesome
                        AiProvider.DEEPSEEK -> Icons.Default.Psychology
                        AiProvider.CUSTOM -> Icons.Default.Tune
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
                        AiProvider.GEMINI -> "https://generativelanguage.googleapis.com"
                        AiProvider.DEEPSEEK -> "https://api.deepseek.com"
                        AiProvider.CUSTOM -> "OpenAI-compatible endpoint"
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
                text = "Gemini की उपलब्ध Models आपकी API Key से सीधे API द्वारा लाई जा सकती हैं।",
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
                    text = if (state.isFetchingModels) "Models लोड हो रहे हैं..." else "Gemini Models API से लाएँ",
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
