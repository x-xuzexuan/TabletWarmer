package com.tabletwarmer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalZoneParserTest {

    @Test
    fun parseTempCelsius_handlesMillidegreesAndDegrees() {
        assertEquals(45.2, ThermalZoneParser.parseTempCelsius("45200\n")!!, 0.001)
        assertEquals(45.0, ThermalZoneParser.parseTempCelsius("45")!!, 0.001)
        assertEquals(-5.0, ThermalZoneParser.parseTempCelsius("-5000")!!, 0.001)
    }

    @Test
    fun parseTempCelsius_rejectsInvalidAndOutOfRange() {
        assertNull(ThermalZoneParser.parseTempCelsius("abc"))
        assertNull(ThermalZoneParser.parseTempCelsius(""))
        assertNull(ThermalZoneParser.parseTempCelsius("999999"))
    }

    @Test
    fun isRelevantZoneType_matchesSocAndCpuZonesOnly() {
        assertTrue(ThermalZoneParser.isRelevantZoneType("cpu-0-0"))
        assertTrue(ThermalZoneParser.isRelevantZoneType("soc_thermal"))
        assertTrue(ThermalZoneParser.isRelevantZoneType("tsens_tz_sensor1"))
        assertFalse(ThermalZoneParser.isRelevantZoneType("battery"))
        assertFalse(ThermalZoneParser.isRelevantZoneType("bms"))
    }
}
