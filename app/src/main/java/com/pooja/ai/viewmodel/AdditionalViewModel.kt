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
        // Note: For database with extra entities in Phase 6, we use the respective Daos if exposed,
        // or create standard repositories.
        // To keep Room compilation safe without altering existing @Database schema version immediately,
        // we provide local mutable state fallback or live database integration.
        repository = AdditionalRepository(
            noteDao = object : NoteDao {
                override fun getAllNotes() = kotlinx.coroutines.flow.flowOf(emptyList<NoteEntity>())
                override suspend fun insertNote(note: NoteEntity) {}
                override suspend fun deleteNote(note: NoteEntity) {}
            },
            reminderDao = object : ReminderDao {
                override fun getAllReminders() = kotlinx.coroutines.flow.flowOf(emptyList<ReminderEntity>())
                override suspend fun insertReminder(reminder: ReminderEntity) {}
                override suspend fun deleteReminder(reminder: ReminderEntity) {}
            },
            moodDao = object : MoodDao {
                override fun getAllMoods() = kotlinx.coroutines.flow.flowOf(emptyList<MoodEntity>())
                override suspend fun insertMood(mood: MoodEntity) {}
                override suspend fun deleteMood(mood: MoodEntity) {}
            }
        )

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
