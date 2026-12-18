package com.tabletwarmer.tile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.tabletwarmer.core.WarmerPrefs
import com.tabletwarmer.service.WarmerService
import com.tabletwarmer.service.WarmerSnapshot
import com.tabletwarmer.service.WarmerStateBus
import com.tabletwarmer.thermal.ThermalMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

class WarmerTileService : TileService() {

    private var listenScope: CoroutineScope? = null
    private var listenJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listenJob?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        listenScope = scope
        listenJob = scope.launch {
            WarmerStateBus.state.collect { snapshot ->
                refreshTile(snapshot)
            }
        }
    }

    override fun onStopListening() {
        listenJob?.cancel()
        listenJob = null
        listenScope?.cancel()
        listenScope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (WarmerStateBus.state.value.isRunning) {
            WarmerService.stop(this)
        } else {
            unlockAndRun {
                WarmerService.start(this)
            }
        }
    }

    private fun refreshTile(snapshot: WarmerSnapshot) {
        val batteryTemp = if (snapshot.isRunning) {
            snapshot.batteryTempC
        } else {
            ThermalMonitor.readBatteryStatus(this).tempCelsius
        }
        val targetTemp = WarmerPrefs(this).effectiveTargetC()
        updateTileUi(snapshot.isRunning, batteryTemp, targetTemp)
    }

    private fun updateTileUi(isRunning: Boolean, batteryTempC: Double, targetTempC: Double) {
        val tile = qsTile ?: return
        tile.state = if (isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "均温器"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (isRunning) {
                String.format(Locale.US, "%.1f°C → %.1f°C", batteryTempC, targetTempC)
            } else {
                String.format(Locale.US, "已停 · 目标 %.1f°C", targetTempC)
            }
        }
        tile.updateTile()
    }
}
