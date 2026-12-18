package com.tabletwarmer.weather

import com.tabletwarmer.core.WarmingPolicy

data class TempSample(
    val timestampMs: Long,
    val tempC: Double
)

enum class TargetSource {
    WEATHER_LIVE,
    WEATHER_HOURLY_FALLBACK,
    WEATHER_PAUSED,
    MANUAL
}

data class ResolvedTarget(
    val targetC: Double,
    val weatherPaused: Boolean,
    val ambientUsedC: Double?,
    val source: TargetSource
)

/**
 * Pure-Kotlin serializer & resolver for weather history and same-hour fallback.
 */
object WeatherHistoryStore {

    fun parseSeries(raw: String): List<TempSample> {
        if (raw.isBlank()) return emptyList()
        return raw.split(';').mapNotNull { entry ->
            val parts = entry.split(',')
            if (parts.size != 2) return@mapNotNull null
            val ts = parts[0].toLongOrNull() ?: return@mapNotNull null
            val temp = parts[1].toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@mapNotNull null
            TempSample(ts, temp)
        }
    }

    fun appendAndEncodeSeries(raw: String, sample: TempSample, maxCount: Int = 48): String {
        if (!sample.tempC.isFinite()) return raw
        val updated = (parseSeries(raw) + sample).takeLast(maxCount)
        return updated.joinToString(";") { "${it.timestampMs},${it.tempC}" }
    }

    fun parseHourlyMap(raw: String): Map<Int, Double> {
        if (raw.isBlank()) return emptyMap()
        val result = mutableMapOf<Int, Double>()
        for (entry in raw.split(';')) {
            val parts = entry.split('=')
            if (parts.size != 2) continue
            val hour = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: continue
            val temp = parts[1].toDoubleOrNull()?.takeIf { it.isFinite() } ?: continue
            result[hour] = temp
        }
        return result
    }

    fun updateHourlyMap(raw: String, hour: Int, tempC: Double): String {
        if (hour !in 0..23 || !tempC.isFinite()) return raw
        val map = parseHourlyMap(raw).toMutableMap()
        map[hour] = tempC
        return map.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value}" }
    }

    fun resolveTarget(
        autoWeatherEnabled: Boolean,
        liveAmbientC: Double?,
        hourlyFallbackC: Double?,
        manualTargetC: Double
    ): ResolvedTarget {
        val manual = WarmingPolicy.clampTargetCelsius(manualTargetC)
        if (!autoWeatherEnabled) {
            return ResolvedTarget(manual, weatherPaused = false, ambientUsedC = null, source = TargetSource.MANUAL)
        }
        val (ambient, source) = when {
            liveAmbientC != null -> liveAmbientC to TargetSource.WEATHER_LIVE
            hourlyFallbackC != null -> hourlyFallbackC to TargetSource.WEATHER_HOURLY_FALLBACK
            else -> return ResolvedTarget(manual, weatherPaused = false, ambientUsedC = null, source = TargetSource.MANUAL)
        }
        val mapped = WarmingPolicy.computeWeatherTargetCelsius(ambient)
        return if (mapped == null) {
            ResolvedTarget(manual, weatherPaused = true, ambientUsedC = ambient, source = TargetSource.WEATHER_PAUSED)
        } else {
            ResolvedTarget(mapped, weatherPaused = false, ambientUsedC = ambient, source = source)
        }
    }
}
