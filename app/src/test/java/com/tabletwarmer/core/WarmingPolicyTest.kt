package com.tabletwarmer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WarmingPolicyTest {

    @Test
    fun clampTargetCelsius_clamps16To36AndRoundsToHalfDegree() {
        assertEquals(16.0, WarmingPolicy.clampTargetCelsius(12.0), 0.001)
        assertEquals(20.5, WarmingPolicy.clampTargetCelsius(20.3), 0.001)
        assertEquals(36.0, WarmingPolicy.clampTargetCelsius(40.0), 0.001)
        assertEquals(20.0, WarmingPolicy.clampTargetCelsius(Double.NaN), 0.001)
        assertEquals(20.0, WarmingPolicy.clampTargetCelsius(Double.POSITIVE_INFINITY), 0.001)
    }

    @Test
    fun computeWeatherTargetCelsius_mapsAmbientContinuouslyAndPausesAt20() {
        assertEquals(36.0, WarmingPolicy.computeWeatherTargetCelsius(-5.0)!!, 0.001)
        assertEquals(36.0, WarmingPolicy.computeWeatherTargetCelsius(0.0)!!, 0.001)
        assertEquals(33.0, WarmingPolicy.computeWeatherTargetCelsius(5.0)!!, 0.001)
        assertEquals(30.0, WarmingPolicy.computeWeatherTargetCelsius(10.0)!!, 0.001)
        assertEquals(23.0, WarmingPolicy.computeWeatherTargetCelsius(15.0)!!, 0.001)
        assertEquals(18.8, WarmingPolicy.computeWeatherTargetCelsius(18.0)!!, 0.001)
        assertEquals(16.1, WarmingPolicy.computeWeatherTargetCelsius(19.9)!!, 0.001)
        assertNull(WarmingPolicy.computeWeatherTargetCelsius(20.0))
        assertNull(WarmingPolicy.computeWeatherTargetCelsius(25.0))
    }

    @Test
    fun evaluateSafetyDecision_stopsWhenNotMaintainingAndTargetReached() {
        val decision = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 30.0,
            targetTempC = 30.0,
            batteryPct = 80,
            lowBatteryCutoffPct = 15,
            socTempC = 40.0,
            useRootThermal = true,
            elapsedWarmingMs = 1_000L,
            cycleElapsedMs = 1_000L,
            maintainTempEnabled = false,
            wasMaintainingStandby = false,
            weatherPaused = false
        )
        assertEquals(StopReason.TARGET_REACHED, decision.stopReason)
        assertEquals(0.0, decision.dutyCycle, 0.001)
    }

    @Test
    fun evaluateSafetyDecision_maintainsWithinMinusTwoDegreeHysteresis() {
        // Reaches target 30.0 -> enters standby with 0.0 duty
        val reached = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 30.0,
            targetTempC = 30.0,
            batteryPct = 80,
            lowBatteryCutoffPct = 15,
            socTempC = null,
            useRootThermal = false,
            elapsedWarmingMs = 60_000L,
            cycleElapsedMs = 2_000L,
            maintainTempEnabled = true,
            wasMaintainingStandby = false,
            weatherPaused = false
        )
        assertEquals(StopReason.NONE, reached.stopReason)
        assertTrue(reached.isMaintainingStandby)
        assertEquals(0.0, reached.dutyCycle, 0.001)

        // Drops to 28.5 (within -2°C) -> stays in standby
        val hold = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 28.5,
            targetTempC = 30.0,
            batteryPct = 80,
            lowBatteryCutoffPct = 15,
            socTempC = null,
            useRootThermal = false,
            elapsedWarmingMs = 120_000L,
            cycleElapsedMs = 2_000L,
            maintainTempEnabled = true,
            wasMaintainingStandby = true,
            weatherPaused = false
        )
        assertEquals(StopReason.NONE, hold.stopReason)
        assertTrue(hold.isMaintainingStandby)
        assertEquals(0.0, hold.dutyCycle, 0.001)

        // Drops to 28.0 (target - 2.0) -> resumes warming
        val resume = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 28.0,
            targetTempC = 30.0,
            batteryPct = 80,
            lowBatteryCutoffPct = 15,
            socTempC = null,
            useRootThermal = false,
            elapsedWarmingMs = 180_000L,
            cycleElapsedMs = 2_000L,
            maintainTempEnabled = true,
            wasMaintainingStandby = true,
            weatherPaused = false
        )
        assertEquals(StopReason.NONE, resume.stopReason)
        assertFalse(resume.isMaintainingStandby)
        assertTrue(resume.dutyCycle > 0.0)
    }

    @Test
    fun evaluateSafetyDecision_pausesWhenWeatherAbove20() {
        val paused = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 18.0,
            targetTempC = 24.0,
            batteryPct = 80,
            lowBatteryCutoffPct = 15,
            socTempC = null,
            useRootThermal = false,
            elapsedWarmingMs = 5_000L,
            cycleElapsedMs = 5_000L,
            maintainTempEnabled = true,
            wasMaintainingStandby = false,
            weatherPaused = true
        )
        assertEquals(StopReason.WEATHER_PAUSED, paused.stopReason)
        assertEquals(0.0, paused.dutyCycle, 0.001)
    }

    @Test
    fun evaluateSafetyDecision_stopsOnLowBattery() {
        val decision = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 12.0,
            targetTempC = 20.0,
            batteryPct = 15,
            lowBatteryCutoffPct = 15,
            socTempC = null,
            useRootThermal = false,
            elapsedWarmingMs = 5_000L,
            cycleElapsedMs = 5_000L
        )
        assertEquals(StopReason.LOW_BATTERY, decision.stopReason)
        assertEquals(0.0, decision.dutyCycle, 0.001)
    }

    @Test
    fun evaluateSafetyDecision_softStartsBelowFiveDegrees() {
        val decision = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 3.5,
            targetTempC = 36.0,
            batteryPct = 90,
            lowBatteryCutoffPct = 15,
            socTempC = 25.0,
            useRootThermal = true,
            elapsedWarmingMs = 10_000L,
            cycleElapsedMs = 2_000L
        )
        assertEquals(StopReason.NONE, decision.stopReason)
        assertTrue(decision.isSoftStart)
        assertEquals(0.40, decision.dutyCycle, 0.001)
    }

    @Test
    fun evaluateSafetyDecision_nonRootPulsesWorkAndRest() {
        val work = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 12.0,
            targetTempC = 30.0,
            batteryPct = 80,
            lowBatteryCutoffPct = 15,
            socTempC = null,
            useRootThermal = false,
            elapsedWarmingMs = 25_000L,
            cycleElapsedMs = 5_000L
        )
        assertEquals(0.65, work.dutyCycle, 0.001)
        assertFalse(work.isCoolingDown)

        val rest = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 12.0,
            targetTempC = 30.0,
            batteryPct = 80,
            lowBatteryCutoffPct = 15,
            socTempC = null,
            useRootThermal = false,
            elapsedWarmingMs = 31_000L,
            cycleElapsedMs = 11_000L
        )
        assertEquals(0.0, rest.dutyCycle, 0.001)
        assertTrue(rest.isCoolingDown)
    }

    @Test
    fun evaluateSafetyDecision_rootModeCapsSocAt55Celsius() {
        val hot = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 14.0,
            targetTempC = 30.0,
            batteryPct = 80,
            lowBatteryCutoffPct = 15,
            socTempC = 55.0,
            useRootThermal = true,
            elapsedWarmingMs = 30_000L,
            cycleElapsedMs = 2_000L
        )
        assertEquals(0.25, hot.dutyCycle, 0.001)
        assertTrue(hot.isCoolingDown)

        val normal = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = 14.0,
            targetTempC = 30.0,
            batteryPct = 80,
            lowBatteryCutoffPct = 15,
            socTempC = 48.0,
            useRootThermal = true,
            elapsedWarmingMs = 30_000L,
            cycleElapsedMs = 2_000L
        )
        assertEquals(0.90, normal.dutyCycle, 0.001)
        assertFalse(normal.isCoolingDown)
    }
}
