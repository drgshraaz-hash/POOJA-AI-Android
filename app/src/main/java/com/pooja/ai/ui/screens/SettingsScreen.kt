package com.pooja.ai.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pooja.ai.viewmodel.AdditionalViewModel

@Composable
fun SettingsScreen(viewModel: AdditionalViewModel = viewModel()) {
    var selectedLanguage by remember { mutableStateOf("हिंदी (Hindi)") }
    var selectedVoice by remember { mutableStateOf("Indian Female") }
    var ttsSpeed by remember { mutableFloatStateOf(1.0f) }
    var apiKeyInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("सेटिंग्स (Settings)", style = MaterialTheme.typography.titleLarge)

        // Weather Widget Preview
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("लाइव मौसम (Open-Meteo)", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text("तापमान: ${viewModel.weatherTemp}", style = MaterialTheme.typography.bodyLarge)
            }
        }

        // Voice settings
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("आवाज़ और भाषा (Voice & Language)", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                Text("वर्तमान भाषा: $selectedLanguage")
                Text("चुनी गई आवाज़: $selectedVoice (Indian Female)")
                Spacer(modifier = Modifier.height(8.dp))
                Text("TTS स्पीड: ${String.format("%.1f", ttsSpeed)}x")
                Slider(
                    value = ttsSpeed,
                    onValueChange = { ttsSpeed = it },
                    valueRange = 0.5f..2.0f
                )
            }
        }

        // Gemini API Key Secure Setting
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Gemini API Key सुरक्षा", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    placeholder = { Text("API Key यहाँ सुरक्षित दर्ज करें...") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = { /* Save API Key securely */ }) {
                    Text("API Key सेव करें")
                }
            }
        }
    }
}
