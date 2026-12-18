package com.tabletwarmer.core

import kotlin.math.roundToInt

enum class StopReason {
    NONE,
    TARGET_REACHED,
    LOW_BATTERY,
    WEATHER_PAUSED
}

data class SafetyDecision(
    val stopReason: StopReason,
    val dutyCycle: Double,
    val isCoolingDown: Boolean,
    val isSoftStart: Boolean,
    val isMaintainingStandby: Boolean = false
)

/**
 * Pure-Kotlin thermal and safety policy for tablet warming.
 */
object WarmingPolicy {
    const val MIN_TARGET_C = 16.0
    const val MAX_TARGET_C = 36.0
    const val DEFAULT_TARGET_C = 20.0
    const val MAINTAIN_HYSTERESIS_C = 2.0
    const val WEATHER_PAUSE_AMBIENT_C = 20.0
    const val DEFAULT_LOW_BATTERY_CUTOFF_PCT = 15
    const val SOC_SOFT_CAP_C = 55.0

    private const val SOFT_START_TEMP_C = 5.0
    private const val SOFT_START_DURATION_MS = 20_000L
    private const val SOFT_START_DUTY = 0.40

    private const val NON_ROOT_WORK_MS = 10_000L
    private const val NON_ROOT_CYCLE_MS = 13_000L
    private const val NON_ROOT_WORK_DUTY = 0.65

    private const val ROOT_NORMAL_DUTY = 0.90
    private const val ROOT_COOLDOWN_DUTY = 0.25

    fun clampTargetCelsius(value: Double): Double {
        if (!value.isFinite()) return DEFAULT_TARGET_C
        val clamped = value.coerceIn(MIN_TARGET_C, MAX_TARGET_C)
        return (clamped * 2.0).roundToInt() / 2.0
    }

    /**
     * Continuous piecewise weather-to-target function (0.1°C precision):
     * - <= 0°C       -> 36.0°C
     * - 0°C..10°C    -> 36.0 - 0.6 * ambient (10°C -> 30.0°C)
     * - 10°C..<20°C  -> 30.0 - 1.4 * (ambient - 10.0) (smoothly down to 16.0°C)
     * - >= 20°C      -> null (pause warming)
     */
    fun computeWeatherTargetCelsius(ambientCelsius: Double): Double? {
        if (!ambientCelsius.isFinite()) return null
        if (ambientCelsius >= WEATHER_PAUSE_AMBIENT_C) return null
        val raw = when {
            ambientCelsius <= 0.0 -> MAX_TARGET_C
            ambientCelsius <= 10.0 -> 36.0 - ambientCelsius * 0.6
            else -> 30.0 - (ambientCelsius - 10.0) * 1.4
        }
        val clamped = raw.coerceIn(MIN_TARGET_C, MAX_TARGET_C)
        return (clamped * 10.0).roundToInt() / 10.0
    }

    fun evaluateSafetyDecision(
        batteryTempC: Double,
        targetTempC: Double,
        batteryPct: Int,
        lowBatteryCutoffPct: Int,
        socTempC: Double?,
        useRootThermal: Boolean,
        elapsedWarmingMs: Long,
        cycleElapsedMs: Long,
        maintainTempEnabled: Boolean = false,
        wasMaintainingStandby: Boolean = false,
        weatherPaused: Boolean = false
    ): SafetyDecision {
        if (weatherPaused) {
            return SafetyDecision(
                stopReason = StopReason.WEATHER_PAUSED,
                dutyCycle = 0.0,
                isCoolingDown = false,
                isSoftStart = false,
                isMaintainingStandby = false
            )
        }
        if (batteryPct <= lowBatteryCutoffPct) {
            return SafetyDecision(
                stopReason = StopReason.LOW_BATTERY,
                dutyCycle = 0.0,
                isCoolingDown = false,
                isSoftStart = false,
                isMaintainingStandby = false
            )
        }

        val boundedTarget = if (targetTempC.isFinite()) {
            targetTempC.coerceIn(MIN_TARGET_C, MAX_TARGET_C)
        } else {
            DEFAULT_TARGET_C
        }
        if (maintainTempEnabled) {
            val inStandby = if (batteryTempC >= boundedTarget) {
                true
            } else if (wasMaintainingStandby && batteryTempC > boundedTarget - MAINTAIN_HYSTERESIS_C) {
                true
            } else {
                false
            }
            if (inStandby) {
                return SafetyDecision(
                    stopReason = StopReason.NONE,
                    dutyCycle = 0.0,
                    isCoolingDown = false,
                    isSoftStart = false,
                    isMaintainingStandby = true
                )
            }
        } else if (batteryTempC >= boundedTarget) {
            return SafetyDecision(
                stopReason = StopReason.TARGET_REACHED,
                dutyCycle = 0.0,
                isCoolingDown = false,
                isSoftStart = false,
                isMaintainingStandby = false
            )
        }

        val isSoftStart = batteryTempC < SOFT_START_TEMP_C && elapsedWarmingMs < SOFT_START_DURATION_MS

        if (useRootThermal && socTempC != null) {
            if (socTempC >= SOC_SOFT_CAP_C) {
                return SafetyDecision(
                    stopReason = StopReason.NONE,
                    dutyCycle = ROOT_COOLDOWN_DUTY,
                    isCoolingDown = true,
                    isSoftStart = isSoftStart,
                    isMaintainingStandby = false
                )
            }
            val duty = if (isSoftStart) minOf(SOFT_START_DUTY, ROOT_NORMAL_DUTY) else ROOT_NORMAL_DUTY
            return SafetyDecision(
                stopReason = StopReason.NONE,
                dutyCycle = duty,
                isCoolingDown = false,
                isSoftStart = isSoftStart,
                isMaintainingStandby = false
            )
        }

        val phase = (cycleElapsedMs.coerceAtLeast(0L)) % NON_ROOT_CYCLE_MS
        if (phase >= NON_ROOT_WORK_MS) {
            return SafetyDecision(
                stopReason = StopReason.NONE,
                dutyCycle = 0.0,
                isCoolingDown = true,
                isSoftStart = isSoftStart,
                isMaintainingStandby = false
            )
        }
        val duty = if (isSoftStart) minOf(SOFT_START_DUTY, NON_ROOT_WORK_DUTY) else NON_ROOT_WORK_DUTY
        return SafetyDecision(
            stopReason = StopReason.NONE,
            dutyCycle = duty,
            isCoolingDown = false,
            isSoftStart = isSoftStart,
            isMaintainingStandby = false
        )
    }
}
