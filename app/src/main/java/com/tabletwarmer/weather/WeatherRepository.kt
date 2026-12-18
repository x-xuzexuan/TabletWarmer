package com.tabletwarmer.weather

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object WeatherParser {
    fun parseCurrentTempCelsius(json: String): Double? {
        if (json.isBlank()) return null
        return try {
            val root = JSONObject(json)
            val current = root.optJSONObject("current") ?: return null
            if (!current.has("temperature_2m") || current.isNull("temperature_2m")) return null
            val temp = current.getDouble("temperature_2m")
            if (temp.isFinite()) temp else null
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Fetches current ambient temperature from Open-Meteo without API keys.
 * Returns null on offline/error so the caller can fall back to manual target.
 */
class WeatherRepository {
    suspend fun fetchCurrentTempCelsius(lat: Double, lon: Double): Double? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val urlStr =
                "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m"
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
            }
            if (conn.responseCode !in 200..299) return@withContext null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            WeatherParser.parseCurrentTempCelsius(body)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
