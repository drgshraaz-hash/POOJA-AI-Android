package com.pooja.ai.data.repository

import com.pooja.ai.data.local.*
import com.pooja.ai.data.remote.WeatherApiService
import com.pooja.ai.data.remote.WeatherResponse
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import kotlinx.coroutines.flow.Flow

class AdditionalRepository(
    private val noteDao: NoteDao,
    private val reminderDao: ReminderDao,
    private val moodDao: MoodDao
) {
    val allNotes: Flow<List<NoteEntity>> = noteDao.getAllNotes()
    val allReminders: Flow<List<ReminderEntity>> = reminderDao.getAllReminders()
    val allMoods: Flow<List<MoodEntity>> = moodDao.getAllMoods()

    suspend fun saveNote(title: String, content: String) {
        noteDao.insertNote(NoteEntity(title = title, content = content))
    }
    suspend fun deleteNote(note: NoteEntity) { noteDao.deleteNote(note) }

    suspend fun saveReminder(title: String, timeText: String) {
        reminderDao.insertReminder(ReminderEntity(title = title, timeText = timeText))
    }
    suspend fun deleteReminder(reminder: ReminderEntity) { reminderDao.deleteReminder(reminder) }

    suspend fun saveMood(emoji: String, note: String, dateText: String) {
        moodDao.insertMood(MoodEntity(moodEmoji = emoji, note = note, dateText = dateText))
    }
    suspend fun deleteMood(mood: MoodEntity) { moodDao.deleteMood(mood) }

    private val weatherApi: WeatherApiService by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.open-meteo.com/")
            .client(OkHttpClient.Builder().build())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(WeatherApiService::class.java)
    }

    suspend fun fetchWeather(lat: Double, lon: Double): Result<WeatherResponse> {
        return try {
            val response = weatherApi.getWeather(lat, lon)
            Result.success(response)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
