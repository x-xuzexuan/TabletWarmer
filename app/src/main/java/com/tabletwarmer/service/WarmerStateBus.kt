package com.tabletwarmer.service

import com.tabletwarmer.core.StopReason
import com.tabletwarmer.core.WarmingPolicy
import com.tabletwarmer.weather.TargetSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WarmerSnapshot(
    val isRunning: Boolean = false,
    val batteryTempC: Double = 20.0,
    val socTempC: Double? = null,
    val batteryPct: Int = 100,
    val targetTempC: Double = WarmingPolicy.DEFAULT_TARGET_C,
    val dutyCycle: Double = 0.0,
    val isCoolingDown: Boolean = false,
    val isSoftStart: Boolean = false,
    val isMaintainingStandby: Boolean = false,
    val weatherPaused: Boolean = false,
    val targetSource: TargetSource = TargetSource.MANUAL,
    val stopReason: StopReason = StopReason.NONE,
    val usingRoot: Boolean = false,
    val elapsedSec: Long = 0L,
    val batteryHistory: List<Double> = emptyList(),
    val socHistory: List<Double> = emptyList()
)

object WarmerStateBus {
    private val _state = MutableStateFlow(WarmerSnapshot())
    val state: StateFlow<WarmerSnapshot> = _state.asStateFlow()

    fun update(snapshot: WarmerSnapshot) {
        _state.value = snapshot
    }
}
