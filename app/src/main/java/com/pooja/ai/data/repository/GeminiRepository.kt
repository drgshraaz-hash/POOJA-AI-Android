package com.pooja.ai.data.repository

import com.pooja.ai.data.remote.*
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

class GeminiRepository(private val apiKey: String) {

    private val api: GeminiApiService by lazy {
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BODY
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(logging)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        Retrofit.Builder()
            .baseUrl("https://generativelanguage.googleapis.com/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(GeminiApiService::class.java)
    }

    suspend fun getPoojaResponse(prompt: String): Result<String> {
        return try {
            if (apiKey.isBlank() || apiKey == "YOUR_GEMINI_API_KEY") {
                return Result.failure(Exception("Gemini API Key सेट नहीं है। कृपया local.properties में GEMINI_API_KEY डालें।"))
            }

            // System prompt to give Pooja her sweet, caring Indian female AI assistant persona in Hindi/Hinglish
            val systemInstruction = "आप 'पूजा' (POOJA AI) हैं—एक बहुत ही प्यारी, बुद्धिमान और परवाह करने वाली भारतीय महिला एआई असिस्टेंट। आप हमेशा हिंदी और हिंग्लिश में प्राकृतिक और दोस्ताना तरीके से बात करती हैं। आप कभी भी रोबोटिक चैटबॉट की तरह बात नहीं करतीं। यूजर का संदेश है: "
            
            val fullPrompt = systemInstruction + prompt

            val request = GeminiRequest(
                contents = listOf(
                    Content(parts = listOf(Part(text = fullPrompt)))
                )
            )

            val response = api.generateContent(apiKey, request)
            val reply = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text

            if (!reply.isNullOrBlank()) {
                Result.success(reply)
            } else {
                Result.failure(Exception("Gemini से कोई जवाब नहीं मिला।"))
            }
        } catch (e: Exception) {
            Result.failure(Exception("कनेक्शन या एपीआई एरर: ${e.localizedMessage}"))
        }
    }
}
