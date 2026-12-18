package com.tabletwarmer.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherHistoryStoreTest {

    @Test
    fun appendAndEncodeSeries_capsAtMaxCountAndParsesOrder() {
        var encoded = ""
        for (i in 1..50) {
            encoded = WeatherHistoryStore.appendAndEncodeSeries(
                encoded,
                TempSample(i * 1000L, i.toDouble()),
                maxCount = 48
            )
        }
        val list = WeatherHistoryStore.parseSeries(encoded)
        assertEquals(48, list.size)
        assertEquals(3.0, list.first().tempC, 0.001)
        assertEquals(50.0, list.last().tempC, 0.001)
    }

    @Test
    fun hourlyMap_storesAndRetrievesByHour() {
        var raw = ""
        raw = WeatherHistoryStore.updateHourlyMap(raw, 8, 5.5)
        raw = WeatherHistoryStore.updateHourlyMap(raw, 14, 12.0)
        val map = WeatherHistoryStore.parseHourlyMap(raw)
        assertEquals(5.5, map[8]!!, 0.001)
        assertEquals(12.0, map[14]!!, 0.001)
        assertNull(map[22])
    }

    @Test
    fun resolveTarget_usesSameHourFallbackWhenOfflineAndPausesAt20() {
        val live = WeatherHistoryStore.resolveTarget(
            autoWeatherEnabled = true,
            liveAmbientC = 10.0,
            hourlyFallbackC = 5.0,
            manualTargetC = 22.0
        )
        assertEquals(30.0, live.targetC, 0.001)
        assertFalse(live.weatherPaused)
        assertEquals(TargetSource.WEATHER_LIVE, live.source)

        val fallback = WeatherHistoryStore.resolveTarget(
            autoWeatherEnabled = true,
            liveAmbientC = null,
            hourlyFallbackC = 0.0,
            manualTargetC = 22.0
        )
        assertEquals(36.0, fallback.targetC, 0.001)
        assertFalse(fallback.weatherPaused)
        assertEquals(TargetSource.WEATHER_HOURLY_FALLBACK, fallback.source)

        val paused = WeatherHistoryStore.resolveTarget(
            autoWeatherEnabled = true,
            liveAmbientC = null,
            hourlyFallbackC = 21.0,
            manualTargetC = 22.0
        )
        assertTrue(paused.weatherPaused)
        assertEquals(TargetSource.WEATHER_PAUSED, paused.source)
    }
}
