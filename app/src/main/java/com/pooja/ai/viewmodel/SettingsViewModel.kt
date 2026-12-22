package com.pooja.ai.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.data.repository.AiRepository
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.ApiConfig
import com.pooja.ai.data.settings.Personality
import com.pooja.ai.data.settings.SettingsRepository
import kotlinx.coroutines.launch

enum class ConnectionStatus {
    NOT_CONNECTED,
    TESTING,
    CONNECTED,
    ERROR
}

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository(application)
    private val aiRepository = AiRepository()

    var provider by mutableStateOf(repository.getProvider())
        private set

    var apiKey by mutableStateOf(repository.getApiKey(repository.getProvider()))
        private set

    var model by mutableStateOf(repository.getModel(repository.getProvider()))
        private set

    var customBaseUrl by mutableStateOf(repository.getCustomBaseUrl())
        private set

    var personality by mutableStateOf(repository.getPersonality())
        private set

    var themeMode by mutableStateOf(repository.getThemeMode())
        private set

    var voiceGender by mutableStateOf(repository.getVoiceGender())
        private set

    var speechRate by mutableStateOf(repository.getSpeechRate())
        private set

    var voiceOutputEnabled by mutableStateOf(repository.isVoiceOutputEnabled())
        private set

    var connectionStatus by mutableStateOf(ConnectionStatus.NOT_CONNECTED)
        private set

    var statusMessage by mutableStateOf("API Key सेव करें और Test Connection दबाएँ।")
        private set

    var isTesting by mutableStateOf(false)
        private set

    fun selectProvider(newProvider: AiProvider) {
        if (newProvider == provider) return
        provider = newProvider
        repository.setProvider(newProvider)
        apiKey = repository.getApiKey(newProvider)
        model = repository.getModel(newProvider)
        resetStatus("Not Connected — API Key सेव करके Test Connection दबाएँ।")
    }

    fun updateApiKeyInput(value: String) {
        apiKey = value
        if (connectionStatus == ConnectionStatus.CONNECTED || connectionStatus == ConnectionStatus.ERROR) {
            resetStatus("API Key बदली है — Save करके Test Connection दबाएँ।")
        }
    }

    fun saveApiKey() {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) {
            connectionStatus = ConnectionStatus.ERROR
            statusMessage = "API Key खाली है। कृपया पहले API Key डालें।"
            return
        }
        apiKey = trimmed
        repository.saveApiKey(provider, trimmed)
        resetStatus("API Key सुरक्षित सेव हो गई (Keystore Encrypted) • अब Test Connection दबाएँ।")
    }

    fun removeApiKey() {
        repository.removeApiKey(provider)
        apiKey = ""
        resetStatus("API Key हटा दी गई।")
    }

    fun updateCustomBaseUrl(value: String) {
        customBaseUrl = value
        repository.setCustomBaseUrl(value)
        if (connectionStatus == ConnectionStatus.CONNECTED) {
            resetStatus("Base URL बदला — फिर से Test Connection दबाएँ।")
        }
    }

    fun updateModel(value: String) {
        model = value
        repository.setModel(provider, value)
        if (connectionStatus == ConnectionStatus.CONNECTED) {
            resetStatus("Model बदला — फिर से Test Connection दबाएँ।")
        }
    }

    fun testConnection() {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isBlank()) {
            connectionStatus = ConnectionStatus.ERROR
            statusMessage = "API Key खाली है। कृपया पहले API Key डालें और Save करें।"
            return
        }
        if (isTesting) return
        if (provider == AiProvider.CUSTOM) {
            val base = customBaseUrl.trim()
            if (base.isBlank() || (!base.startsWith("http://") && !base.startsWith("https://"))) {
                connectionStatus = ConnectionStatus.ERROR
                statusMessage = "Base URL सही नहीं है (http:// या https:// से शुरू होना चाहिए)।"
                return
            }
        }
        val config = ApiConfig(
            provider = provider,
            apiKey = trimmedKey,
            model = model.trim(),
            customBaseUrl = customBaseUrl.trim()
        )
        isTesting = true
        connectionStatus = ConnectionStatus.TESTING
        statusMessage = "API से कनेक्ट हो रहा है..."
        viewModelScope.launch {
            val result = aiRepository.testConnection(config)
            isTesting = false
            result.fold(
                onSuccess = { message ->
                    connectionStatus = ConnectionStatus.CONNECTED
                    statusMessage = message
                },
                onFailure = { error ->
                    connectionStatus = ConnectionStatus.ERROR
                    statusMessage = error.localizedMessage ?: "Connection failed"
                }
            )
        }
    }

    fun updatePersonality(value: Personality) {
        personality = value
        repository.setPersonality(value)
    }

    fun updateThemeMode(mode: String) {
        themeMode = mode
        repository.setThemeMode(mode)
    }

    fun updateVoiceGender(gender: String) {
        voiceGender = gender
        repository.setVoiceGender(gender)
    }

    fun updateSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.5f, 2.0f)
        repository.setSpeechRate(speechRate)
    }

    fun updateVoiceOutputEnabled(enabled: Boolean) {
        voiceOutputEnabled = enabled
        repository.setVoiceOutputEnabled(enabled)
    }

    private fun resetStatus(message: String) {
        connectionStatus = ConnectionStatus.NOT_CONNECTED
        statusMessage = message
        isTesting = false
    }
}
