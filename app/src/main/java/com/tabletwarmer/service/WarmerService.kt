package com.tabletwarmer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import com.tabletwarmer.R
import com.tabletwarmer.core.StopReason
import com.tabletwarmer.core.WarmerPrefs
import com.tabletwarmer.core.WarmingPolicy
import com.tabletwarmer.engine.HeatingEngine
import com.tabletwarmer.thermal.ThermalMonitor
import com.tabletwarmer.tile.WarmerTileService
import com.tabletwarmer.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class WarmerService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = HeatingEngine()
    private var loopJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var prefs: WarmerPrefs
    private val batteryHistory = ArrayDeque<Double>(40)
    private val socHistory = ArrayDeque<Double>(40)

    override fun onCreate() {
        super.onCreate()
        prefs = WarmerPrefs(this)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopWarming(StopReason.NONE)
            ACTION_TOGGLE -> {
                if (WarmerStateBus.state.value.isRunning) {
                    stopWarming(StopReason.NONE)
                } else {
                    startWarming()
                }
            }
            ACTION_START, null -> startWarming()
        }
        return START_NOT_STICKY
    }

    private fun recordBatteryPoint(tempC: Double) {
        if (batteryHistory.size >= 40) batteryHistory.removeFirst()
        batteryHistory.addLast(tempC)
    }

    private fun recordSocPoint(tempC: Double?) {
        if (tempC == null || !tempC.isFinite()) return
        if (socHistory.size >= 40) socHistory.removeFirst()
        socHistory.addLast(tempC)
    }

    private fun acquireWakeLockIfNeeded() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TabletWarmer::WarmLock").apply {
            setReferenceCounted(false)
            acquire(30 * 60 * 1000L)
        }
    }

    private fun releaseWakeLockIfHeld() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun startWarming() {
        if (loopJob?.isActive == true) return
        val initialBattery = ThermalMonitor.readBatteryStatus(this)
        recordBatteryPoint(initialBattery.tempCelsius)
        val resolved = prefs.resolveTarget()
        val preDecision = WarmingPolicy.evaluateSafetyDecision(
            batteryTempC = initialBattery.tempCelsius,
            targetTempC = resolved.targetC,
            batteryPct = initialBattery.levelPct,
            lowBatteryCutoffPct = prefs.lowBatteryCutoffPct,
            socTempC = null,
            useRootThermal = prefs.useRootThermal,
            elapsedWarmingMs = 0L,
            cycleElapsedMs = 0L,
            maintainTempEnabled = prefs.maintainTempEnabled,
            wasMaintainingStandby = false,
            weatherPaused = resolved.weatherPaused
        )
        val initialSnapshot = WarmerSnapshot(
            isRunning = preDecision.stopReason == StopReason.NONE,
            batteryTempC = initialBattery.tempCelsius,
            socTempC = null,
            batteryPct = initialBattery.levelPct,
            targetTempC = resolved.targetC,
            dutyCycle = preDecision.dutyCycle,
            isCoolingDown = preDecision.isCoolingDown,
            isSoftStart = preDecision.isSoftStart,
            isMaintainingStandby = preDecision.isMaintainingStandby,
            weatherPaused = resolved.weatherPaused,
            targetSource = resolved.source,
            stopReason = preDecision.stopReason,
            usingRoot = prefs.useRootThermal,
            elapsedSec = 0L,
            batteryHistory = batteryHistory.toList(),
            socHistory = socHistory.toList()
        )
        startInForeground(buildNotification(initialSnapshot))
        if (preDecision.stopReason != StopReason.NONE) {
            WarmerStateBus.update(initialSnapshot)
            requestTileUpdate()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        WarmerStateBus.update(initialSnapshot)
        requestTileUpdate()

        if (!preDecision.isMaintainingStandby) {
            acquireWakeLockIfNeeded()
        }
        engine.start()
        val startMonoMs = SystemClock.elapsedRealtime()
        var wasStandby = preDecision.isMaintainingStandby

        loopJob = scope.launch {
            while (isActive) {
                val nowMono = SystemClock.elapsedRealtime()
                val elapsed = nowMono - startMonoMs
                val battery = ThermalMonitor.readBatteryStatus(this@WarmerService)
                recordBatteryPoint(battery.tempCelsius)

                var useRoot = prefs.useRootThermal
                val socResult = if (wasStandby) {
                    com.tabletwarmer.thermal.SocReadResult(null, false)
                } else {
                    ThermalMonitor.readMaxSocTemp(useRoot)
                }
                if (useRoot && socResult.rootFailed) {
                    prefs.useRootThermal = false
                    useRoot = false
                }
                recordSocPoint(socResult.tempCelsius)
                val currentResolved = prefs.resolveTarget()
                val decision = WarmingPolicy.evaluateSafetyDecision(
                    batteryTempC = battery.tempCelsius,
                    targetTempC = currentResolved.targetC,
                    batteryPct = battery.levelPct,
                    lowBatteryCutoffPct = prefs.lowBatteryCutoffPct,
                    socTempC = socResult.tempCelsius,
                    useRootThermal = useRoot,
                    elapsedWarmingMs = elapsed,
                    cycleElapsedMs = elapsed,
                    maintainTempEnabled = prefs.maintainTempEnabled,
                    wasMaintainingStandby = wasStandby,
                    weatherPaused = currentResolved.weatherPaused
                )
                wasStandby = decision.isMaintainingStandby
                engine.setDutyCycle(decision.dutyCycle)
                if (decision.isMaintainingStandby) {
                    releaseWakeLockIfHeld()
                } else if (decision.stopReason == StopReason.NONE) {
                    acquireWakeLockIfNeeded()
                }

                val snapshot = WarmerSnapshot(
                    isRunning = decision.stopReason == StopReason.NONE,
                    batteryTempC = battery.tempCelsius,
                    socTempC = socResult.tempCelsius,
                    batteryPct = battery.levelPct,
                    targetTempC = currentResolved.targetC,
                    dutyCycle = decision.dutyCycle,
                    isCoolingDown = decision.isCoolingDown,
                    isSoftStart = decision.isSoftStart,
                    isMaintainingStandby = decision.isMaintainingStandby,
                    weatherPaused = currentResolved.weatherPaused,
                    targetSource = currentResolved.source,
                    stopReason = decision.stopReason,
                    usingRoot = useRoot,
                    elapsedSec = elapsed / 1000L,
                    batteryHistory = batteryHistory.toList(),
                    socHistory = socHistory.toList()
                )
                WarmerStateBus.update(snapshot)
                requestTileUpdate()

                if (decision.stopReason != StopReason.NONE) {
                    withContext(Dispatchers.Main) {
                        stopWarming(decision.stopReason)
                    }
                    break
                }
                val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification(snapshot))
                // Low-power 15s polling while maintaining standby; 1s polling while heating
                delay(if (decision.isMaintainingStandby) 15_000L else 1_000L)
            }
        }
    }

    private fun stopWarming(reason: StopReason) {
        loopJob?.cancel()
        loopJob = null
        releaseWakeLockIfHeld()

        val battery = ThermalMonitor.readBatteryStatus(this)
        val resolved = prefs.resolveTarget()
        val finalSnapshot = WarmerSnapshot(
            isRunning = false,
            batteryTempC = battery.tempCelsius,
            socTempC = null,
            batteryPct = battery.levelPct,
            targetTempC = resolved.targetC,
            dutyCycle = 0.0,
            isCoolingDown = false,
            isSoftStart = false,
            isMaintainingStandby = false,
            weatherPaused = resolved.weatherPaused,
            targetSource = resolved.source,
            stopReason = reason,
            usingRoot = prefs.useRootThermal,
            elapsedSec = 0L,
            batteryHistory = batteryHistory.toList(),
            socHistory = socHistory.toList()
        )
        WarmerStateBus.update(finalSnapshot)
        requestTileUpdate()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        scope.launch {
            engine.stop()
        }
    }

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "平板暖机状态",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "显示实时电池温度、目标温度与一键停止按钮"
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(snapshot: WarmerSnapshot): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WarmerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val socText = snapshot.socTempC?.let {
            String.format(Locale.US, " | SoC %.1f°C", it)
        } ?: ""
        val modeText = when {
            snapshot.isMaintainingStandby -> "恒温待机 (±2°C)"
            snapshot.isSoftStart -> "低温缓启动"
            snapshot.isCoolingDown -> "间歇散热中"
            else -> "均衡暖机中"
        }
        val text = String.format(
            Locale.US,
            "%s · 电池 %.1f°C → %.1f°C%s",
            modeText,
            snapshot.batteryTempC,
            snapshot.targetTempC,
            socText
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_warmer_tile)
            .setContentTitle("均温器 运行中")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "停止暖机", stopIntent)
            .build()
    }

    private fun requestTileUpdate() {
        try {
            TileService.requestListeningState(this, ComponentName(this, WarmerTileService::class.java))
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        engine.stop()
        releaseWakeLockIfHeld()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.tabletwarmer.action.START"
        const val ACTION_STOP = "com.tabletwarmer.action.STOP"
        const val ACTION_TOGGLE = "com.tabletwarmer.action.TOGGLE"
        private const val CHANNEL_ID = "warmer_channel"
        private const val NOTIFICATION_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, WarmerService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, WarmerService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
