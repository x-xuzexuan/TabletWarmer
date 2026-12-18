package com.tabletwarmer.core

/**
 * Parses Linux sysfs thermal_zone temperatures and filters SoC/CPU zone types.
 */
object ThermalZoneParser {
    private val SOC_KEYWORDS = listOf("cpu", "soc", "tsens", "ap", "cpuss", "gold", "prime")
    private val EXCLUDED_KEYWORDS = listOf("batt", "battery", "bms", "chg", "charger", "usb")

    fun parseTempCelsius(raw: String): Double? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val value = trimmed.toDoubleOrNull() ?: return null
        val celsius = if (kotlin.math.abs(value) >= 1000.0) value / 1000.0 else value
        return if (celsius in -100.0..150.0) celsius else null
    }

    fun isRelevantZoneType(type: String): Boolean {
        val lower = type.trim().lowercase()
        if (lower.isEmpty()) return false
        if (EXCLUDED_KEYWORDS.any { lower.contains(it) }) return false
        return SOC_KEYWORDS.any { lower.contains(it) }
    }
}
