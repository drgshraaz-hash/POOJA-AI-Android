package com.pooja.ai.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.data.local.*
import com.pooja.ai.data.repository.AdditionalRepository
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AdditionalViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: AdditionalRepository

    var notes by mutableStateOf<List<NoteEntity>>(emptyList())
        private set
    var reminders by mutableStateOf<List<ReminderEntity>>(emptyList())
        private set
    var moods by mutableStateOf<List<MoodEntity>>(emptyList())
        private set

    var weatherTemp by mutableStateOf<String>("मौसम लोड हो रहा है...")
        private set

    init {
        val db = PoojaDatabase.getDatabase(application)
        repository = AdditionalRepository(
            noteDao = db.noteDao(),
            reminderDao = db.reminderDao(),
            moodDao = db.moodDao()
        )
        viewModelScope.launch {
            repository.allNotes.collectLatest { notes = it }
        }
        viewModelScope.launch {
            repository.allReminders.collectLatest { reminders = it }
        }
        viewModelScope.launch {
            repository.allMoods.collectLatest { moods = it }
        }
        fetchWeatherInfo(28.6139, 77.2090) // Default New Delhi coordinates
    }

    fun fetchWeatherInfo(lat: Double, lon: Double) {
        viewModelScope.launch {
            val result = repository.fetchWeather(lat, lon)
            result.fold(
                onSuccess = { res ->
                    val temp = res.current?.temperature_2m
                    weatherTemp = if (temp != null) "$temp °C" else "तापमान उपलब्ध नहीं"
                },
                onFailure = {
                    weatherTemp = "मौसम लोड करने में त्रुटि"
                }
            )
        }
    }
}
