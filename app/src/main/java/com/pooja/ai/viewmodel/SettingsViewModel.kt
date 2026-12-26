package com.pooja.ai.viewmodel

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.assistant.AssistantLauncher
import com.pooja.ai.data.repository.AiRepository
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.ApiConfig
import com.pooja.ai.data.settings.AvatarQuality
import com.pooja.ai.data.settings.PersonaMode
import com.pooja.ai.data.settings.Personality
import com.pooja.ai.data.localai.LocalAiManager
import com.pooja.ai.data.localai.LocalAiPolicy
import com.pooja.ai.data.localai.LocalAiStatus
import com.pooja.ai.data.localai.RecommendedLocalModel
import com.pooja.ai.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class ConnectionStatus {
    NOT_CONNECTED,
    TESTING,
    CONNECTED,
    ERROR
}

data class ProviderUiState(
    val provider: AiProvider,
    val apiKey: String,
    val model: String,
    val customBaseUrl: String,
    val availableModels: List<String>,
    val connectionStatus: ConnectionStatus = ConnectionStatus.NOT_CONNECTED,
    val statusMessage: String = "API Key सेव करें और Test Connection दबाएँ।",
    val isTesting: Boolean = false,
    val isFetchingModels: Boolean = false
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository(application)
    private val aiRepository = AiRepository()
    private val localAiManager = LocalAiManager(application)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var localAiJob: Job? = null

    var activeProvider by mutableStateOf(repository.getProvider())
        private set

    var providerStates by mutableStateOf(createInitialStates())
        private set

    var personality by mutableStateOf(repository.getPersonality())
        private set

    var personaMode by mutableStateOf(repository.getPersonaMode())
        private set

    var themeMode by mutableStateOf(repository.getThemeMode())
        private set

    var voiceGender by mutableStateOf(repository.getVoiceGender())
        private set

    var voiceName by mutableStateOf(repository.getVoiceName())
        private set

    var speechRate by mutableStateOf(repository.getSpeechRate())
        private set

    var voiceOutputEnabled by mutableStateOf(repository.isVoiceOutputEnabled())
        private set

    var voicePitch by mutableStateOf(repository.getVoicePitch())
        private set

    var wakeWordEnabled by mutableStateOf(repository.isWakeWordEnabled())
        private set

    var alwaysReadyMode by mutableStateOf(repository.isAlwaysReadyMode())
        private set

    var continuousConversation by mutableStateOf(repository.isContinuousConversation())
        private set

    var bargeInEnabled by mutableStateOf(repository.isBargeInEnabled())
        private set

    var offlineSpeechPreferred by mutableStateOf(repository.isOfflineSpeechPreferred())
        private set

    var webSearchEnabled by mutableStateOf(repository.isWebSearchEnabled())
        private set

    var directCallEnabled by mutableStateOf(repository.isDirectCallEnabled())
        private set

    var preferLocalAi by mutableStateOf(repository.isPreferLocalAi())
        private set

    var localAiOnly by mutableStateOf(repository.isLocalAiOnly())
        private set

    var localAiStatus by mutableStateOf<LocalAiStatus?>(null)
        private set

    var localAiBusy by mutableStateOf(false)
        private set

    var localAiProgressLabel by mutableStateOf("")
        private set

    var localAiProgressPercent by mutableStateOf<Int?>(null)
        private set

    var localAiFeedback by mutableStateOf("")
        private set

    var localTemperature by mutableStateOf(repository.getLocalAiTemperature())
        private set

    var localContextSize by mutableStateOf(repository.getLocalAiContextSize())
        private set

    val recommendedLocalModels: List<RecommendedLocalModel>
        get() = localAiManager.recommendedModels()

    // Legacy 3D avatar setting (rollback/experimental only; active avatar is 2D)
    var avatar3DEnabled by mutableStateOf(repository.isAvatar3DEnabled())
        private set

    var avatarQuality by mutableStateOf(repository.getAvatarQuality())
        private set

    var avatarAnimationIntensity by mutableStateOf(repository.getAvatarAnimationIntensity())
        private set

    var avatarVoiceSyncEnabled by mutableStateOf(repository.isAvatarVoiceSyncEnabled())
        private set

    var avatarBackgroundFxEnabled by mutableStateOf(repository.isAvatarBackgroundFxEnabled())
        private set

    var networkOnline by mutableStateOf(checkOnline())
        private set

    init {
        refreshLocalAiStatus()
    }

    fun refreshNetworkStatus() {
        val current = checkOnline()
        if (current != networkOnline) networkOnline = current
    }

    fun refreshLocalAiStatus() {
        try {
            localAiStatus = localAiManager.status()
        } catch (e: Exception) {
            localAiFeedback = "Local AI status पढ़ी नहीं जा सकी: ${e.localizedMessage ?: "error"}"
        }
    }

    private fun checkOnline(): Boolean {
        return try {
            val cm = getApplication<Application>()
                .getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Exception) {
            false
        }
    }

    private fun createInitialStates(): Map<AiProvider, ProviderUiState> {
        return AiProvider.values().associateWith { provider ->
            ProviderUiState(
                provider = provider,
                apiKey = repository.getApiKey(provider),
                model = repository.getModel(provider),
                customBaseUrl = repository.getCustomBaseUrl(),
                availableModels = provider.models
            )
        }
    }

    fun stateFor(provider: AiProvider): ProviderUiState {
        return providerStates[provider] ?: ProviderUiState(
            provider = provider,
            apiKey = repository.getApiKey(provider),
            model = repository.getModel(provider),
            customBaseUrl = repository.getCustomBaseUrl(),
            availableModels = provider.models
        )
    }

    private fun updateProviderState(
        provider: AiProvider,
        transform: (ProviderUiState) -> ProviderUiState
    ) {
        val current = providerStates[provider] ?: return
        providerStates = providerStates + (provider to transform(current))
    }

    fun activateProvider(provider: AiProvider) {
        if (activeProvider == provider) return
        activeProvider = provider
        repository.setProvider(provider)
    }

    fun isProviderConfigured(provider: AiProvider): Boolean {
        if (!provider.isRealProvider) return false
        if (provider == AiProvider.LOCAL) {
            refreshLocalAiStatus()
            return localAiStatus?.ready == true
        }
        val state = providerStates[provider] ?: return false
        return state.apiKey.isNotBlank() && state.model.isNotBlank()
    }

    fun saveApiKey(provider: AiProvider) {
        if (provider == AiProvider.LOCAL) {
            refreshLocalAiStatus()
            return
        }
        val state = stateFor(provider)
        val trimmed = state.apiKey.trim()
        if (trimmed.isBlank()) {
            updateProviderState(provider) {
                it.copy(
                    connectionStatus = ConnectionStatus.ERROR,
                    statusMessage = "API Key खाली है। कृपया पहले API Key डालें।"
                )
            }
            return
        }
        repository.saveApiKey(provider, trimmed)
        updateProviderState(provider) {
            it.copy(
                apiKey = trimmed,
                connectionStatus = ConnectionStatus.NOT_CONNECTED,
                statusMessage = "API Key सुरक्षित सेव हो गई (Keystore Encrypted) • अब Test Connection दबाएँ।"
            )
        }
    }

    fun removeApiKey(provider: AiProvider) {
        repository.removeApiKey(provider)
        updateProviderState(provider) {
            it.copy(
                apiKey = "",
                connectionStatus = ConnectionStatus.NOT_CONNECTED,
                statusMessage = "API Key हटा दी गई।"
            )
        }
    }

    fun updateApiKeyInput(provider: AiProvider, value: String) {
        updateProviderState(provider) { state ->
            if (state.apiKey == value) return@updateProviderState state
            val wasResolved = state.connectionStatus == ConnectionStatus.CONNECTED ||
                state.connectionStatus == ConnectionStatus.ERROR
            state.copy(
                apiKey = value,
                connectionStatus = if (wasResolved) ConnectionStatus.NOT_CONNECTED else state.connectionStatus,
                statusMessage = if (wasResolved) "API Key बदली है — Save करके Test Connection दबाएँ।" else state.statusMessage
            )
        }
    }

    fun updateCustomBaseUrl(value: String) {
        repository.setCustomBaseUrl(value)
        updateProviderState(AiProvider.CUSTOM) { state ->
            val wasConnected = state.connectionStatus == ConnectionStatus.CONNECTED
            state.copy(
                customBaseUrl = value,
                connectionStatus = if (wasConnected) ConnectionStatus.NOT_CONNECTED else state.connectionStatus,
                statusMessage = if (wasConnected) "Base URL बदला — फिर से Test Connection दबाएँ।" else state.statusMessage
            )
        }
    }

    fun updateModel(provider: AiProvider, value: String) {
        val trimmed = value.trim()
        repository.setModel(provider, trimmed)
        updateProviderState(provider) { state ->
            val wasConnected = state.connectionStatus == ConnectionStatus.CONNECTED
            state.copy(
                model = trimmed,
                connectionStatus = if (wasConnected) ConnectionStatus.NOT_CONNECTED else state.connectionStatus,
                statusMessage = if (wasConnected) "Model बदला — फिर से Test Connection दबाएँ।" else state.statusMessage
            )
        }
    }

    fun testConnection(provider: AiProvider) {
        if (provider == AiProvider.LOCAL) {
            refreshLocalAiStatus()
            val status = localAiStatus
            val ready = status?.ready == true
            updateProviderState(provider) {
                it.copy(
                    isTesting = false,
                    connectionStatus = if (ready) ConnectionStatus.CONNECTED else ConnectionStatus.ERROR,
                    statusMessage = if (ready) {
                        "DREAM Personal AI तैयार है (on-device inference)।"
                    } else {
                        status?.blockingReason ?: status?.statusText ?: "DREAM Personal AI तैयार नहीं है।"
                    }
                )
            }
            return
        }
        val state = stateFor(provider)
        val trimmedKey = state.apiKey.trim()
        if (trimmedKey.isBlank()) {
            updateProviderState(provider) {
                it.copy(
                    connectionStatus = ConnectionStatus.ERROR,
                    statusMessage = "API Key खाली है। कृपया पहले API Key डालें और Save करें।"
                )
            }
            return
        }
        if (state.isTesting) return
        val savedKey = repository.getApiKey(provider).trim()
        if (savedKey != trimmedKey) {
            updateProviderState(provider) {
                it.copy(
                    connectionStatus = ConnectionStatus.ERROR,
                    statusMessage = "पहले Save API Key दबाएँ, फिर Test Connection करें।"
                )
            }
            return
        }
        if (provider == AiProvider.CUSTOM) {
            val base = state.customBaseUrl.trim()
            if (base.isBlank() || (!base.startsWith("http://") && !base.startsWith("https://"))) {
                updateProviderState(provider) {
                    it.copy(
                        connectionStatus = ConnectionStatus.ERROR,
                        statusMessage = "Base URL सही नहीं है (http:// या https:// से शुरू होना चाहिए)।"
                    )
                }
                return
            }
        }
        val config = ApiConfig(
            provider = provider,
            apiKey = trimmedKey,
            model = state.model.trim(),
            customBaseUrl = state.customBaseUrl.trim()
        )
        updateProviderState(provider) {
            it.copy(
                isTesting = true,
                connectionStatus = ConnectionStatus.TESTING,
                statusMessage = "API से कनेक्ट हो रहा है..."
            )
        }
        viewModelScope.launch {
            val result = aiRepository.testConnection(config)
            result.fold(
                onSuccess = { message ->
                    updateProviderState(provider) {
                        it.copy(
                            isTesting = false,
                            connectionStatus = ConnectionStatus.CONNECTED,
                            statusMessage = message
                        )
                    }
                },
                onFailure = { error ->
                    updateProviderState(provider) {
                        it.copy(
                            isTesting = false,
                            connectionStatus = ConnectionStatus.ERROR,
                            statusMessage = error.localizedMessage ?: "Connection failed"
                        )
                    }
                }
            )
        }
    }

    fun fetchGeminiModels() = fetchModels(AiProvider.GEMINI)

    fun fetchModels(provider: AiProvider) {
        if (provider == AiProvider.AUTO) return
        if (provider == AiProvider.LOCAL) {
            refreshLocalAiStatus()
            updateProviderState(provider) {
                it.copy(
                    statusMessage = localAiStatus?.statusText ?: "DREAM Personal AI offline GGUF model है — Settings में model import/download करें।"
                )
            }
            return
        }
        val state = stateFor(provider)
        val key = state.apiKey.trim()
        if (key.isBlank()) {
            updateProviderState(provider) {
                it.copy(
                    connectionStatus = ConnectionStatus.ERROR,
                    statusMessage = "Models लाने के लिए पहले ${provider.label} API Key डालें।"
                )
            }
            return
        }
        if (state.isFetchingModels) return
        updateProviderState(provider) { it.copy(isFetchingModels = true) }
        viewModelScope.launch {
            val result = aiRepository.fetchModels(
                provider = provider,
                apiKey = key,
                customBaseUrl = state.customBaseUrl.trim()
            )
            result.fold(
                onSuccess = { models ->
                    updateProviderState(provider) { current ->
                        val currentInList = current.model in models
                        current.copy(
                            availableModels = models,
                            isFetchingModels = false,
                            statusMessage = if (currentInList) {
                                "उपलब्ध ${provider.label} Models लोड हो गए (${models.size})।"
                            } else {
                                "Models लोड हुए, लेकिन '${current.model}' उपलब्ध सूची में नहीं है। कृपया Model चुनें।"
                            }
                        )
                    }
                },
                onFailure = { error ->
                    updateProviderState(provider) {
                        it.copy(
                            isFetchingModels = false,
                            connectionStatus = ConnectionStatus.ERROR,
                            statusMessage = error.localizedMessage ?: "${provider.label} Models लोड नहीं हो सके।"
                        )
                    }
                }
            )
        }
    }

    fun updateDirectCallEnabled(enabled: Boolean) {
        directCallEnabled = enabled
        repository.setDirectCallEnabled(enabled)
    }

    fun updatePreferLocalAi(enabled: Boolean) {
        preferLocalAi = enabled
        repository.setPreferLocalAi(enabled)
    }

    fun updateLocalAiOnly(enabled: Boolean) {
        localAiOnly = enabled
        repository.setLocalAiOnly(enabled)
        notifyAssistant()
    }

    private fun publishLocalProgress(downloadedBytes: Long, totalBytes: Long?, label: String) {
        val percent = if (totalBytes != null && totalBytes > 0L) {
            LocalAiPolicy.progressPercent(downloadedBytes, totalBytes)
        } else {
            null
        }
        mainHandler.post {
            localAiProgressLabel = if (totalBytes != null && totalBytes > 0L) {
                "$label ${LocalAiPolicy.formatBytes(downloadedBytes)} / ${LocalAiPolicy.formatBytes(totalBytes)} ($percent%)"
            } else {
                "$label ${LocalAiPolicy.formatBytes(downloadedBytes)}"
            }
            localAiProgressPercent = percent
        }
    }

    private fun startLocalAiTask(
        startLabel: String,
        block: suspend (onProgress: (Long, Long?, String) -> Unit) -> Result<String>
    ) {
        if (localAiBusy) return
        localAiBusy = true
        localAiFeedback = startLabel
        localAiProgressLabel = startLabel
        localAiProgressPercent = null
        localAiJob = viewModelScope.launch {
            try {
                val result = block { downloaded, total, label ->
                    publishLocalProgress(downloaded, total, label)
                }
                result.fold(
                    onSuccess = { message ->
                        localAiFeedback = message
                        updateProviderState(AiProvider.LOCAL) {
                            it.copy(statusMessage = message)
                        }
                    },
                    onFailure = { error ->
                        localAiFeedback = error.localizedMessage ?: "Local AI operation विफल रहा।"
                        updateProviderState(AiProvider.LOCAL) {
                            it.copy(statusMessage = localAiFeedback)
                        }
                    }
                )
            } catch (e: CancellationException) {
                localAiFeedback = "Local model task रद्द कर दिया गया।"
                throw e
            } catch (e: Exception) {
                localAiFeedback = e.localizedMessage ?: "Local AI operation विफल रहा।"
            } finally {
                localAiBusy = false
                localAiProgressLabel = ""
                localAiProgressPercent = null
                localAiJob = null
                refreshLocalAiStatus()
            }
        }
    }

    fun importLocalModel(uri: Uri) {
        startLocalAiTask("Model import हो रहा है…") { onProgress ->
            localAiManager.importModel(uri, onProgress)
        }
    }

    fun downloadLocalModel(url: String, sha256: String) {
        startLocalAiTask("Model download शुरू हो रहा है…") { onProgress ->
            localAiManager.downloadModel(url, sha256, onProgress)
        }
    }

    fun cancelLocalAiTask() {
        localAiManager.cancel()
        localAiJob?.cancel()
        localAiJob = null
        if (localAiBusy) {
            localAiBusy = false
            localAiFeedback = "Local model task रद्द कर दिया गया।"
        }
        localAiProgressLabel = ""
        localAiProgressPercent = null
        refreshLocalAiStatus()
    }

    fun deleteLocalModel(id: String? = null) {
        if (localAiBusy) cancelLocalAiTask()
        val removed = if (id == null) localAiManager.deleteModel() else localAiManager.deleteModel(id)
        localAiFeedback = if (removed) "Local GGUF model delete कर दिया गया।" else "कोई installed model नहीं मिला।"
        refreshLocalAiStatus()
    }

    fun switchLocalModel(id: String) {
        if (localAiBusy) return
        localAiManager.switchModel(id).fold(
            onSuccess = { message -> localAiFeedback = message },
            onFailure = { error -> localAiFeedback = error.localizedMessage ?: "Model switch नहीं हो सका।" }
        )
        refreshLocalAiStatus()
        updateProviderState(AiProvider.LOCAL) { it.copy(statusMessage = localAiFeedback) }
    }

    fun updateLocalTemperature(value: Float) {
        val clamped = value.coerceIn(0f, 1.5f)
        localTemperature = clamped
        repository.setLocalAiTemperature(clamped)
    }

    fun updateLocalContextSize(size: Int) {
        val normalized = if (size in SettingsRepository.LOCAL_AI_CONTEXT_SIZES) size else 2048
        localContextSize = normalized
        repository.setLocalAiContextSize(normalized)
    }

    override fun onCleared() {
        try { localAiManager.close() } catch (ignored: Exception) {}
        super.onCleared()
    }

    fun updateWebSearchEnabled(enabled: Boolean) {
        webSearchEnabled = enabled
        repository.setWebSearchEnabled(enabled)
    }

    fun updatePersonality(value: Personality) {
        personality = value
        repository.setPersonality(value)
    }

    fun updatePersonaMode(mode: PersonaMode) {
        personaMode = mode
        repository.setPersonaMode(mode)
    }


    fun updateThemeMode(mode: String) {
        val normalized = if (mode == SettingsRepository.THEME_LIGHT) SettingsRepository.THEME_LIGHT
        else SettingsRepository.THEME_DARK
        themeMode = normalized
        repository.setThemeMode(normalized)
    }

    fun updateVoiceGender(gender: String) {
        voiceGender = gender
        repository.setVoiceGender(gender)
        // A gender change returns to automatic gender-appropriate voice choice.
        if (voiceName.isNotBlank()) {
            voiceName = ""
            repository.setVoiceName("")
        }
        notifyAssistant()
    }

    fun updateVoiceName(name: String) {
        val trimmed = name.trim()
        voiceName = trimmed
        repository.setVoiceName(trimmed)
        notifyAssistant()
    }

    fun updateSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.5f, 2.0f)
        repository.setSpeechRate(speechRate)
        notifyAssistant()
    }

    fun updateVoiceOutputEnabled(enabled: Boolean) {
        voiceOutputEnabled = enabled
        repository.setVoiceOutputEnabled(enabled)
        notifyAssistant()
    }

    fun updateVoicePitch(pitch: Float) {
        voicePitch = pitch.coerceIn(0.6f, 1.6f)
        repository.setVoicePitch(voicePitch)
        notifyAssistant()
    }

    fun updateWakeWordEnabled(enabled: Boolean) {
        wakeWordEnabled = enabled
        repository.setWakeWordEnabled(enabled)
        notifyAssistant()
    }

    fun updateAlwaysReadyMode(enabled: Boolean) {
        alwaysReadyMode = enabled
        repository.setAlwaysReadyMode(enabled)
    }

    fun updateContinuousConversation(enabled: Boolean) {
        continuousConversation = enabled
        repository.setContinuousConversation(enabled)
        notifyAssistant()
    }

    fun updateBargeInEnabled(enabled: Boolean) {
        bargeInEnabled = enabled
        repository.setBargeInEnabled(enabled)
        notifyAssistant()
    }

    fun updateOfflineSpeechPreferred(enabled: Boolean) {
        offlineSpeechPreferred = enabled
        repository.setOfflineSpeechPreferred(enabled)
        notifyAssistant()
    }

    fun updateAvatar3DEnabled(enabled: Boolean) {
        avatar3DEnabled = enabled
        repository.setAvatar3DEnabled(enabled)
    }

    fun updateAvatarQuality(quality: AvatarQuality) {
        avatarQuality = quality
        repository.setAvatarQuality(quality)
    }

    fun updateAvatarAnimationIntensity(intensity: Float) {
        val clamped = (Math.round(intensity * 10f) / 10f)
            .coerceIn(SettingsRepository.MIN_AVATAR_INTENSITY, SettingsRepository.MAX_AVATAR_INTENSITY)
        avatarAnimationIntensity = clamped
        repository.setAvatarAnimationIntensity(clamped)
    }

    fun updateAvatarVoiceSyncEnabled(enabled: Boolean) {
        avatarVoiceSyncEnabled = enabled
        repository.setAvatarVoiceSyncEnabled(enabled)
    }

    fun updateAvatarBackgroundFxEnabled(enabled: Boolean) {
        avatarBackgroundFxEnabled = enabled
        repository.setAvatarBackgroundFxEnabled(enabled)
    }

    private fun notifyAssistant() {
        try {
            AssistantLauncher.refreshIfActive(getApplication())
        } catch (e: Exception) {
            // Service may not be running.
        }
    }
}
