package com.tabletwarmer.thermal

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.tabletwarmer.core.ThermalZoneParser
import java.io.File
import java.util.concurrent.TimeUnit

data class BatteryStatus(
    val tempCelsius: Double,
    val levelPct: Int
)

data class SocReadResult(
    val tempCelsius: Double?,
    val rootFailed: Boolean
)

object ThermalMonitor {
    fun readBatteryStatus(context: Context): BatteryStatus {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 200) ?: 200
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 50) ?: 50
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        return BatteryStatus(
            tempCelsius = tempTenths / 10.0,
            levelPct = ((level * 100.0) / scale).toInt().coerceIn(0, 100)
        )
    }

    /**
     * Reads maximum SoC/CPU temperature.
     * When [useRoot] is false, never invokes `su` and only checks readable sysfs entries silently.
     */
    fun readMaxSocTemp(useRoot: Boolean): SocReadResult {
        val direct = readSysfsDirectly()
        if (direct != null || !useRoot) return SocReadResult(direct, rootFailed = false)
        return readSysfsViaRoot()
    }

    private fun readSysfsDirectly(): Double? {
        val dir = File("/sys/class/thermal")
        val zones = dir.listFiles { file -> file.name.startsWith("thermal_zone") } ?: return null
        var maxTemp: Double? = null
        for (zone in zones) {
            try {
                val typeFile = File(zone, "type")
                val tempFile = File(zone, "temp")
                if (!typeFile.canRead() || !tempFile.canRead()) continue
                val type = typeFile.readText()
                if (!ThermalZoneParser.isRelevantZoneType(type)) continue
                val temp = ThermalZoneParser.parseTempCelsius(tempFile.readText()) ?: continue
                if (maxTemp == null || temp > maxTemp) maxTemp = temp
            } catch (_: Exception) {
                // Ignore SELinux or unreadable zone
            }
        }
        return maxTemp
    }

    private fun readSysfsViaRoot(): SocReadResult {
        var process: Process? = null
        return try {
            val cmd = "for z in /sys/class/thermal/thermal_zone*; do " +
                "echo \$(cat \"\$z/type\" 2>/dev/null):\$(cat \"\$z/temp\" 2>/dev/null); done"
            process = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(1500, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return SocReadResult(null, rootFailed = true)
            }
            if (process.exitValue() != 0) return SocReadResult(null, rootFailed = true)
            val output = process.inputStream.bufferedReader().use { it.readText() }
            var maxTemp: Double? = null
            for (line in output.lineSequence()) {
                val idx = line.indexOf(':')
                if (idx <= 0) continue
                val type = line.substring(0, idx)
                val rawTemp = line.substring(idx + 1)
                if (!ThermalZoneParser.isRelevantZoneType(type)) continue
                val temp = ThermalZoneParser.parseTempCelsius(rawTemp) ?: continue
                if (maxTemp == null || temp > maxTemp) maxTemp = temp
            }
            SocReadResult(maxTemp, rootFailed = false)
        } catch (_: Exception) {
            SocReadResult(null, rootFailed = true)
        } finally {
            process?.destroy()
        }
    }
}
