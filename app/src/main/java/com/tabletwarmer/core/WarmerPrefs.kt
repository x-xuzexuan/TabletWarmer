package com.tabletwarmer.core

import android.content.Context
import com.tabletwarmer.weather.ResolvedTarget
import com.tabletwarmer.weather.TempSample
import com.tabletwarmer.weather.WeatherHistoryStore
import java.util.Calendar

class WarmerPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("tablet_warmer_prefs", Context.MODE_PRIVATE)

    var manualTargetC: Double
        get() = prefs.getFloat(KEY_MANUAL_TARGET, WarmingPolicy.DEFAULT_TARGET_C.toFloat()).toDouble()
        set(value) {
            val clamped = WarmingPolicy.clampTargetCelsius(value)
            prefs.edit().putFloat(KEY_MANUAL_TARGET, clamped.toFloat()).apply()
        }

    var autoWeatherEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_WEATHER, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_WEATHER, value).apply()

    var maintainTempEnabled: Boolean
        get() = prefs.getBoolean(KEY_MAINTAIN_TEMP, true)
        set(value) = prefs.edit().putBoolean(KEY_MAINTAIN_TEMP, value).apply()

    var useRootThermal: Boolean
        get() = prefs.getBoolean(KEY_USE_ROOT, false)
        set(value) = prefs.edit().putBoolean(KEY_USE_ROOT, value).apply()

    var lowBatteryCutoffPct: Int
        get() = prefs.getInt(KEY_LOW_BATTERY_CUTOFF, WarmingPolicy.DEFAULT_LOW_BATTERY_CUTOFF_PCT)
        set(value) = prefs.edit().putInt(KEY_LOW_BATTERY_CUTOFF, value.coerceIn(5, 50)).apply()

    var lastWeatherAmbientC: Double?
        get() = if (prefs.contains(KEY_WEATHER_AMBIENT)) {
            prefs.getFloat(KEY_WEATHER_AMBIENT, 0f).toDouble()
        } else {
            null
        }
        set(value) {
            val editor = prefs.edit()
            if (value == null) {
                editor.remove(KEY_WEATHER_AMBIENT)
            } else {
                editor.putFloat(KEY_WEATHER_AMBIENT, value.toFloat())
                editor.putLong(KEY_WEATHER_UPDATED_MS, System.currentTimeMillis())
            }
            editor.apply()
        }

    val lastWeatherUpdatedMs: Long
        get() = prefs.getLong(KEY_WEATHER_UPDATED_MS, 0L)

    fun recordWeatherSample(ambientC: Double, nowMs: Long = System.currentTimeMillis()) {
        if (!ambientC.isFinite()) return
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val series = WeatherHistoryStore.appendAndEncodeSeries(
            prefs.getString(KEY_WEATHER_SERIES, "").orEmpty(),
            TempSample(nowMs, ambientC),
            maxCount = 48
        )
        val hourly = WeatherHistoryStore.updateHourlyMap(
            prefs.getString(KEY_WEATHER_HOURLY, "").orEmpty(),
            hour,
            ambientC
        )
        prefs.edit()
            .putFloat(KEY_WEATHER_AMBIENT, ambientC.toFloat())
            .putLong(KEY_WEATHER_UPDATED_MS, nowMs)
            .putString(KEY_WEATHER_SERIES, series)
            .putString(KEY_WEATHER_HOURLY, hourly)
            .apply()
    }

    fun weatherSeries(): List<TempSample> {
        return WeatherHistoryStore.parseSeries(prefs.getString(KEY_WEATHER_SERIES, "").orEmpty())
    }

    fun hourlyHistoryMap(): Map<Int, Double> {
        return WeatherHistoryStore.parseHourlyMap(prefs.getString(KEY_WEATHER_HOURLY, "").orEmpty())
    }

    fun isWeatherRefreshDue(nowMs: Long = System.currentTimeMillis()): Boolean {
        return autoWeatherEnabled && (nowMs - lastWeatherUpdatedMs) >= WEATHER_REFRESH_INTERVAL_MS
    }

    fun resolveTarget(nowMs: Long = System.currentTimeMillis()): ResolvedTarget {
        val live = lastWeatherAmbientC?.takeIf { (nowMs - lastWeatherUpdatedMs) <= WEATHER_CACHE_TTL_MS }
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val hourlyFallback = hourlyHistoryMap()[hour]
        return WeatherHistoryStore.resolveTarget(
            autoWeatherEnabled = autoWeatherEnabled,
            liveAmbientC = live,
            hourlyFallbackC = hourlyFallback,
            manualTargetC = manualTargetC
        )
    }

    fun effectiveTargetC(nowMs: Long = System.currentTimeMillis()): Double {
        return resolveTarget(nowMs).targetC
    }

    companion object {
        const val WEATHER_REFRESH_INTERVAL_MS = 15 * 60 * 1000L
        private const val WEATHER_CACHE_TTL_MS = 60 * 60 * 1000L
        private const val KEY_MANUAL_TARGET = "manual_target_c"
        private const val KEY_AUTO_WEATHER = "auto_weather_enabled"
        private const val KEY_MAINTAIN_TEMP = "maintain_temp_enabled"
        private const val KEY_USE_ROOT = "use_root_thermal"
        private const val KEY_LOW_BATTERY_CUTOFF = "low_battery_cutoff_pct"
        private const val KEY_WEATHER_AMBIENT = "last_weather_ambient_c"
        private const val KEY_WEATHER_UPDATED_MS = "last_weather_updated_ms"
        private const val KEY_WEATHER_SERIES = "weather_series"
        private const val KEY_WEATHER_HOURLY = "weather_hourly_map"
    }
}
