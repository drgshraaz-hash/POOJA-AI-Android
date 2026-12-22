package com.pooja.ai.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pooja.ai.data.voice.PoojaVoiceManager
import com.pooja.ai.ui.components.AiCoreOrb
import com.pooja.ai.ui.components.AiUiState
import com.pooja.ai.ui.components.AudioWaveform
import com.pooja.ai.ui.components.GlassCard
import com.pooja.ai.ui.components.PremiumBackground
import com.pooja.ai.ui.theme.IceWhite
import com.pooja.ai.ui.theme.MutedBlue
import com.pooja.ai.ui.theme.NeonBlue
import com.pooja.ai.ui.theme.NeonCyan
import com.pooja.ai.viewmodel.ChatViewModel
import com.pooja.ai.viewmodel.MemoryViewModel
import com.pooja.ai.viewmodel.SettingsViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
                            text = "FUTURISTIC AI ASSISTANT",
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
                    0 -> HomeScreen(chatViewModel, settingsViewModel)
                    1 -> ScanScreen()
                    2 -> VoiceScreen(chatViewModel, settingsViewModel)
                    3 -> YaadeinScreen()
                    4 -> ChatScreen(chatViewModel)
                }
            }
        }
    }
}

@Composable
fun HomeScreen(chatViewModel: ChatViewModel, settingsViewModel: SettingsViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var aiState by remember { mutableStateOf(AiUiState.IDLE) }
    var statusText by remember { mutableStateOf("बोलने के लिए कोर पर टैप करें") }
    var previewText by remember { mutableStateOf("नमस्ते! मैं पूजा हूँ। आपकी क्या मदद कर सकती हूँ?") }
    var voiceManager by remember { mutableStateOf<PoojaVoiceManager?>(null) }

    DisposableEffect(context) {
        lateinit var manager: PoojaVoiceManager
        manager = PoojaVoiceManager(context) { success ->
            if (success) {
                manager.configure(settingsViewModel.voiceGender, settingsViewModel.speechRate)
                voiceManager = manager
            }
        }
        onDispose { manager.shutdown() }
    }

    LaunchedEffect(settingsViewModel.voiceGender, settingsViewModel.speechRate) {
        voiceManager?.configure(settingsViewModel.voiceGender, settingsViewModel.speechRate)
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spokenText = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                .orEmpty()
            if (spokenText.isNotBlank()) {
                previewText = spokenText
                aiState = AiUiState.PROCESSING
                statusText = "सोच रही हूँ..."
                chatViewModel.sendMessage(spokenText) { reply ->
                    previewText = reply
                    if (settingsViewModel.voiceOutputEnabled) {
                        aiState = AiUiState.SPEAKING
                        statusText = "बोल रही हूँ..."
                        voiceManager?.speak(reply)
                        val duration = (reply.length * 65L).coerceIn(2500L, 20000L)
                        scope.launch {
                            delay(duration)
                            if (aiState == AiUiState.SPEAKING) {
                                aiState = AiUiState.IDLE
                                statusText = "बोलने के लिए कोर पर टैप करें"
                            }
                        }
                    } else {
                        aiState = AiUiState.IDLE
                        statusText = "जवाब तैयार है"
                    }
                }
            } else {
                aiState = AiUiState.IDLE
                statusText = "बोलने के लिए कोर पर टैप करें"
            }
        } else {
            aiState = AiUiState.IDLE
            statusText = "बोलने के लिए कोर पर टैप करें"
        }
    }

    fun startListening() {
        if (aiState == AiUiState.PROCESSING) return
        aiState = AiUiState.LISTENING
        statusText = "सुन रही हूँ..."
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "पूजा सुन रही है... बोलिए")
        }
        try {
            speechLauncher.launch(intent)
        } catch (e: Exception) {
            aiState = AiUiState.IDLE
            statusText = "Speech Recognition उपलब्ध नहीं है।"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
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
                        .background(MaterialTheme.colorScheme.primary)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "POOJA CORE • ${aiState.name}",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 10.sp,
                    letterSpacing = 1.6.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(290.dp)
                    .clickable { startListening() }
            ) {
                AiCoreOrb(
                    state = aiState,
                    modifier = Modifier.fillMaxSize()
                )
                Icon(
                    Icons.Default.Mic,
                    contentDescription = "Start Listening",
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(34.dp)
                )
            }

            AudioWaveform(
                state = aiState,
                modifier = Modifier.fillMaxWidth(0.88f)
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = statusText,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 22.dp,
                contentPadding = 16.dp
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
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = previewText,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 14.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Button(
            onClick = { startListening() },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
                .height(52.dp),
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        ) {
            Icon(Icons.Default.Mic, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "बोलिए",
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
fun ScanScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Default.DocumentScanner,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(64.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Document Scanner / OCR",
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "यह मॉड्यूल जल्द उपलब्ध होगा।",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp
        )
    }
}

@Composable
fun VoiceScreen(chatViewModel: ChatViewModel, settingsViewModel: SettingsViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var voiceManager by remember { mutableStateOf<PoojaVoiceManager?>(null) }
    var recognizedText by remember { mutableStateOf("माइक्रोफ़ोन बटन दबाकर बोलिए...") }
    var aiState by remember { mutableStateOf(AiUiState.IDLE) }
    var statusText by remember { mutableStateOf("तैयार हूँ") }

    DisposableEffect(context) {
        lateinit var manager: PoojaVoiceManager
        manager = PoojaVoiceManager(context) { success ->
            if (success) {
                manager.configure(settingsViewModel.voiceGender, settingsViewModel.speechRate)
                voiceManager = manager
                if (settingsViewModel.voiceOutputEnabled) {
                    manager.speak("नमस्ते! मैं पूजा हूँ। बताइए, आज मैं आपकी क्या मदद करूँ?")
                }
            }
        }
        onDispose { manager.shutdown() }
    }

    LaunchedEffect(settingsViewModel.voiceGender, settingsViewModel.speechRate) {
        voiceManager?.configure(settingsViewModel.voiceGender, settingsViewModel.speechRate)
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val results = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spokenText = results?.firstOrNull() ?: ""
            if (spokenText.isNotBlank()) {
                recognizedText = spokenText
                aiState = AiUiState.PROCESSING
                statusText = "सोच रही हूँ..."
                chatViewModel.sendMessage(spokenText) { reply ->
                    recognizedText = reply
                    if (settingsViewModel.voiceOutputEnabled) {
                        aiState = AiUiState.SPEAKING
                        statusText = "बोल रही हूँ..."
                        voiceManager?.speak(reply)
                        val duration = (reply.length * 65L).coerceIn(2500L, 20000L)
                        scope.launch {
                            delay(duration)
                            if (aiState == AiUiState.SPEAKING) {
                                aiState = AiUiState.IDLE
                                statusText = "तैयार हूँ"
                            }
                        }
                    } else {
                        aiState = AiUiState.IDLE
                        statusText = "जवाब तैयार है"
                    }
                }
            }
        } else {
            aiState = AiUiState.IDLE
            statusText = "तैयार हूँ"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(250.dp)) {
            AiCoreOrb(state = aiState, modifier = Modifier.fillMaxSize())
            Icon(
                Icons.Default.Mic,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(30.dp)
            )
        }

        AudioWaveform(
            state = aiState,
            modifier = Modifier.fillMaxWidth(0.9f)
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = statusText,
            color = MaterialTheme.colorScheme.primary,
            fontSize = 12.sp,
            letterSpacing = 1.2.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 22.dp,
            contentPadding = 16.dp
        ) {
            Text(
                text = recognizedText,
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(28.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FloatingActionButton(
                onClick = {
                    voiceManager?.stop()
                    aiState = AiUiState.IDLE
                    statusText = "तैयार हूँ"
                },
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(Icons.Default.Stop, contentDescription = "Stop Speaking")
            }

            LargeFloatingActionButton(
                onClick = {
                    aiState = AiUiState.LISTENING
                    statusText = "सुन रही हूँ..."
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "पूजा सुन रही है... बोलिए")
                    }
                    try {
                        speechLauncher.launch(intent)
                    } catch (e: Exception) {
                        aiState = AiUiState.IDLE
                        recognizedText = "Speech Recognition उपलब्ध नहीं है।"
                    }
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(
                    Icons.Default.Mic,
                    contentDescription = "Start Recording",
                    modifier = Modifier.size(36.dp)
                )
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

    val memories = viewModel.memories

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
                            "नमस्ते! मैं पूजा हूँ। आज मैं आपकी क्या सहायता करूँ?",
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
