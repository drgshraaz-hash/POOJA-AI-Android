package com.pooja.ai.data.remote

import retrofit2.http.GET
import retrofit2.http.Query

interface WeatherApiService {
    @GET("v1/forecast")
    suspend fun getWeather(
        @Query("latitude") lat: Double,
        @Query("longitude") lon: Double,
        @Query("current") current: String = "temperature_2m,weather_code"
    ): WeatherResponse
}

data class WeatherResponse(
    val current: CurrentWeather?
)

data class CurrentWeather(
    val temperature_2m: Double,
    val weather_code: Int
)
