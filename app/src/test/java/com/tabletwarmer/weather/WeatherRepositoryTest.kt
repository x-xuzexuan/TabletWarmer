package com.tabletwarmer.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherRepositoryTest {

    @Test
    fun parseCurrentTempCelsius_extractsValidTemperature() {
        val json = """{"latitude":30.25,"current":{"time":"2026-12-18T16:00","temperature_2m":6.4}}"""
        assertEquals(6.4, WeatherParser.parseCurrentTempCelsius(json)!!, 0.001)
    }

    @Test
    fun parseCurrentTempCelsius_returnsNullOnMalformedOrMissing() {
        assertNull(WeatherParser.parseCurrentTempCelsius("{bad"))
        assertNull(WeatherParser.parseCurrentTempCelsius("""{"current":{}}"""))
        assertNull(WeatherParser.parseCurrentTempCelsius("""{"current":{"temperature_2m":"NaN"}}"""))
        assertNull(WeatherParser.parseCurrentTempCelsius(""))
    }
}
