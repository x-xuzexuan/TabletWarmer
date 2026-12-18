package com.tabletwarmer.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.tabletwarmer.R
import com.tabletwarmer.core.StopReason
import com.tabletwarmer.core.WarmerPrefs
import com.tabletwarmer.core.WarmingPolicy
import com.tabletwarmer.service.WarmerService
import com.tabletwarmer.service.WarmerSnapshot
import com.tabletwarmer.service.WarmerStateBus
import com.tabletwarmer.thermal.ThermalMonitor
import com.tabletwarmer.weather.TargetSource
import com.tabletwarmer.weather.WeatherAnalysisJobService
import com.tabletwarmer.weather.WeatherRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: WarmerPrefs
    private val weatherRepo = WeatherRepository()

    private lateinit var rootContainer: LinearLayout
    private lateinit var tvPageTitle: TextView
    private lateinit var pageDashboard: LinearLayout
    private lateinit var pageSettings: LinearLayout
    private lateinit var pageWeather: LinearLayout
    private lateinit var navDashboard: MaterialButton
    private lateinit var navSettings: MaterialButton
    private lateinit var navWeather: MaterialButton

    private lateinit var tvStatusBadge: TextView
    private lateinit var tvHeroTemp: TextView
    private lateinit var tvHeroPills: TextView
    private lateinit var tvHeroMeta: TextView
    private lateinit var btnPowerCircle: MaterialButton

    private lateinit var tvDeviceChartSummary: TextView
    private lateinit var chartDevice: SparklineChartView

    private lateinit var tvWeatherSourceTag: TextView
    private lateinit var chartWeatherMini: SparklineChartView
    private lateinit var btnRefreshWeather: MaterialButton

    private lateinit var btnModeAutoWeather: MaterialButton
    private lateinit var btnModeManual: MaterialButton
    private lateinit var switchMaintainTemp: MaterialSwitch

    private lateinit var tvRootModeLabel: TextView
    private lateinit var switchRootThermal: MaterialSwitch

    private lateinit var tvSliderLabel: TextView
    private lateinit var sliderTargetTemp: Slider

    private lateinit var tvWeatherChartHeader: TextView
    private lateinit var chartWeatherFull: SparklineChartView
    private lateinit var tvHourlyHistoryList: TextView

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            refreshWeather()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContentView(R.layout.activity_main)
            prefs = WarmerPrefs(this)
            try {
                WeatherAnalysisJobService.schedule(this)
            } catch (_: Throwable) {
                // Some OEM ROMs restrict JobScheduler; ignore safely
            }

            bindViews()
            applyStatusBarInsets()
            initNavigation()
            initControls()
            observeState()

            if (prefs.autoWeatherEnabled) {
                refreshWeatherIfPermitted()
            }
        } catch (t: Throwable) {
            showFallbackError(t)
        }
    }

    private fun applyStatusBarInsets() {
        val extraTop = (10 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top + extraTop, bars.right, bars.bottom)
            insets
        }
    }

    private fun showFallbackError(t: Throwable) {
        val scroll = ScrollView(this)
        val tv = TextView(this).apply {
            setPadding(48, 48, 48, 48)
            textSize = 14f
            setTextColor(Color.BLACK)
            text = "启动异常：\n${t.javaClass.name}: ${t.message}\n\n${t.stackTraceToString()}"
            setTextIsSelectable(true)
        }
        scroll.addView(tv)
        setContentView(scroll)
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        tvPageTitle = findViewById(R.id.tvPageTitle)
        pageDashboard = findViewById(R.id.pageDashboard)
        pageSettings = findViewById(R.id.pageSettings)
        pageWeather = findViewById(R.id.pageWeather)
        navDashboard = findViewById(R.id.navDashboard)
        navSettings = findViewById(R.id.navSettings)
        navWeather = findViewById(R.id.navWeather)

        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvHeroTemp = findViewById(R.id.tvHeroTemp)
        tvHeroPills = findViewById(R.id.tvHeroPills)
        tvHeroMeta = findViewById(R.id.tvHeroMeta)
        btnPowerCircle = findViewById(R.id.btnPowerCircle)

        tvDeviceChartSummary = findViewById(R.id.tvDeviceChartSummary)
        chartDevice = findViewById(R.id.chartDevice)

        tvWeatherSourceTag = findViewById(R.id.tvWeatherSourceTag)
        chartWeatherMini = findViewById(R.id.chartWeatherMini)
        btnRefreshWeather = findViewById(R.id.btnRefreshWeather)

        btnModeAutoWeather = findViewById(R.id.btnModeAutoWeather)
        btnModeManual = findViewById(R.id.btnModeManual)
        switchMaintainTemp = findViewById(R.id.switchMaintainTemp)

        tvRootModeLabel = findViewById(R.id.tvRootModeLabel)
        switchRootThermal = findViewById(R.id.switchRootThermal)

        tvSliderLabel = findViewById(R.id.tvSliderLabel)
        sliderTargetTemp = findViewById(R.id.sliderTargetTemp)

        tvWeatherChartHeader = findViewById(R.id.tvWeatherChartHeader)
        chartWeatherFull = findViewById(R.id.chartWeatherFull)
        tvHourlyHistoryList = findViewById(R.id.tvHourlyHistoryList)
    }

    private fun initNavigation() {
        fun selectTab(index: Int) {
            pageDashboard.visibility = if (index == 0) View.VISIBLE else View.GONE
            pageSettings.visibility = if (index == 1) View.VISIBLE else View.GONE
            pageWeather.visibility = if (index == 2) View.VISIBLE else View.GONE
            tvPageTitle.text = when (index) {
                1 -> "温控配置"
                2 -> "气温曲线"
                else -> "仪表盘"
            }
            val tabs = listOf(navDashboard, navSettings, navWeather)
            tabs.forEachIndexed { i, btn ->
                if (i == index) {
                    btn.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E6E1DA"))
                    btn.setTextColor(Color.parseColor("#EA5426"))
                } else {
                    btn.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                    btn.setTextColor(Color.parseColor("#736B65"))
                }
            }
        }
        navDashboard.setOnClickListener { selectTab(0) }
        navSettings.setOnClickListener { selectTab(1) }
        navWeather.setOnClickListener { selectTab(2) }
        selectTab(0)
    }

    private fun setSliderSafe(targetC: Double) {
        val safe = WarmingPolicy.clampTargetCelsius(targetC).toFloat().coerceIn(16.0f, 36.0f)
        sliderTargetTemp.value = safe
    }

    private fun initControls() {
        setSliderSafe(prefs.effectiveTargetC())
        switchMaintainTemp.isChecked = prefs.maintainTempEnabled
        switchRootThermal.isChecked = prefs.useRootThermal
        updateModeButtons()
        updateWeatherViews()
        updateSliderLabel()

        sliderTargetTemp.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                prefs.manualTargetC = value.toDouble()
                if (prefs.autoWeatherEnabled) {
                    prefs.autoWeatherEnabled = false
                    updateModeButtons()
                }
                updateSliderLabel()
                renderSnapshot(WarmerStateBus.state.value)
            }
        }

        btnModeAutoWeather.setOnClickListener {
            prefs.autoWeatherEnabled = true
            updateModeButtons()
            refreshWeatherIfPermitted()
            setSliderSafe(prefs.effectiveTargetC())
            updateSliderLabel()
            renderSnapshot(WarmerStateBus.state.value)
        }

        btnModeManual.setOnClickListener {
            prefs.autoWeatherEnabled = false
            updateModeButtons()
            setSliderSafe(prefs.effectiveTargetC())
            updateSliderLabel()
            renderSnapshot(WarmerStateBus.state.value)
        }

        switchMaintainTemp.setOnCheckedChangeListener { _, isChecked ->
            prefs.maintainTempEnabled = isChecked
            renderSnapshot(WarmerStateBus.state.value)
        }

        btnRefreshWeather.setOnClickListener {
            if (hasLocationPermission()) {
                refreshWeather()
            } else {
                permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }

        switchRootThermal.setOnCheckedChangeListener { _, isChecked ->
            prefs.useRootThermal = isChecked
            renderSnapshot(WarmerStateBus.state.value)
        }

        btnPowerCircle.setOnClickListener {
            if (!WarmerStateBus.state.value.isRunning) {
                requestNotificationPermissionIfNeeded()
                WarmerService.start(this)
            } else {
                WarmerService.stop(this)
            }
        }
    }

    private fun updateModeButtons() {
        val activeBg = ColorStateList.valueOf(Color.parseColor("#EA5426"))
        val activeText = Color.WHITE
        val inactiveBg = ColorStateList.valueOf(Color.TRANSPARENT)
        val inactiveText = Color.parseColor("#736B65")
        if (prefs.autoWeatherEnabled) {
            btnModeAutoWeather.backgroundTintList = activeBg
            btnModeAutoWeather.setTextColor(activeText)
            btnModeManual.backgroundTintList = inactiveBg
            btnModeManual.setTextColor(inactiveText)
        } else {
            btnModeAutoWeather.backgroundTintList = inactiveBg
            btnModeAutoWeather.setTextColor(inactiveText)
            btnModeManual.backgroundTintList = activeBg
            btnModeManual.setTextColor(activeText)
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            WarmerStateBus.state.collect { snapshot ->
                renderSnapshot(snapshot)
            }
        }
        lifecycleScope.launch {
            while (isActive) {
                if (!WarmerStateBus.state.value.isRunning) {
                    renderSnapshot(WarmerStateBus.state.value)
                }
                if (prefs.isWeatherRefreshDue() && hasLocationPermission()) {
                    refreshWeather()
                }
                delay(2000L)
            }
        }
    }

    private fun renderSnapshot(snapshot: WarmerSnapshot) {
        val battery = if (snapshot.isRunning) null else ThermalMonitor.readBatteryStatus(this)
        val batteryTemp = battery?.tempCelsius ?: snapshot.batteryTempC
        val batteryPct = battery?.levelPct ?: snapshot.batteryPct
        val resolved = prefs.resolveTarget()

        val statusText = when {
            resolved.weatherPaused || snapshot.stopReason == StopReason.WEATHER_PAUSED -> "● 室外≥20°暂停"
            snapshot.isRunning && snapshot.isMaintainingStandby -> "● 恒温待机"
            snapshot.isRunning && snapshot.isSoftStart -> "● 缓启动中"
            snapshot.isRunning && snapshot.isCoolingDown -> "● 间歇散热"
            snapshot.isRunning -> "● 运行中"
            snapshot.stopReason == StopReason.TARGET_REACHED -> "● 已达标"
            snapshot.stopReason == StopReason.LOW_BATTERY -> "● 低电停机"
            else -> "● 已停止"
        }
        tvStatusBadge.text = statusText
        tvHeroTemp.text = String.format(Locale.US, "%.1f °C", batteryTemp)
        val rootTag = if (prefs.useRootThermal) "Root SoC 保护" else "免 Root 模式"
        val maintainTag = if (prefs.maintainTempEnabled) "恒温 ±2°C" else "达标即停"
        tvHeroPills.text = "$rootTag · $maintainTag"

        val mins = snapshot.elapsedSec / 60
        val secs = snapshot.elapsedSec % 60
        tvHeroMeta.text = String.format(
            Locale.US,
            "目标 %.1f°C   ·   电量 %d%%   ·   时长 %02d:%02d",
            resolved.targetC,
            batteryPct,
            mins,
            secs
        )

        btnPowerCircle.text = if (snapshot.isRunning) "停止" else "开启"
        tvRootModeLabel.text = if (prefs.useRootThermal) "Root 双重控温" else "免 Root 模式"

        val socText = snapshot.socTempC?.let { String.format(Locale.US, "%.1f°C", it) } ?: "--"
        tvDeviceChartSummary.text = String.format(
            Locale.US,
            "电池 %.1f°C · SoC %s · 电量 %d%%",
            batteryTemp,
            socText,
            batteryPct
        )

        val batSeries = if (snapshot.batteryHistory.isNotEmpty()) snapshot.batteryHistory else listOf(batteryTemp)
        val socSeries = when {
            snapshot.socHistory.isNotEmpty() -> snapshot.socHistory
            snapshot.socTempC != null -> listOf(snapshot.socTempC)
            else -> emptyList()
        }
        val targetSeries = List(maxOf(2, batSeries.size)) { resolved.targetC }
        val deviceCurves = buildList {
            add(ChartSeries("电池", batSeries, Color.parseColor("#E67A68")))
            if (socSeries.isNotEmpty()) {
                add(ChartSeries("SoC", socSeries, Color.parseColor("#6CB8C4")))
            }
            add(ChartSeries("目标", targetSeries, Color.parseColor("#8E95B3"), dashed = true))
        }
        chartDevice.setSeries(deviceCurves)
    }

    private fun updateSliderLabel() {
        val resolved = prefs.resolveTarget()
        val mode = when (resolved.source) {
            TargetSource.WEATHER_LIVE -> "天气实时"
            TargetSource.WEATHER_HOURLY_FALLBACK -> "同小时历史"
            TargetSource.WEATHER_PAUSED -> "≥20°C 暂停"
            TargetSource.MANUAL -> "手动"
        }
        tvSliderLabel.text = String.format(
            Locale.US,
            "目标温度：%.1f °C（%s，范围 16°C – 36°C）",
            resolved.targetC,
            mode
        )
    }

    private fun updateWeatherViews() {
        val resolved = prefs.resolveTarget()
        val series = prefs.weatherSeries().map { it.tempC }
        val sourceLabel = when (resolved.source) {
            TargetSource.WEATHER_LIVE -> "实时"
            TargetSource.WEATHER_HOURLY_FALLBACK -> "同小时缓存"
            TargetSource.WEATHER_PAUSED -> "≥20°暂停"
            TargetSource.MANUAL -> "手动"
        }
        tvWeatherSourceTag.text = "$sourceLabel · ${series.size} 条记录"

        val weatherCurves = if (series.isEmpty()) {
            emptyList()
        } else {
            val mappedTargets = series.map { WarmingPolicy.computeWeatherTargetCelsius(it) ?: 16.0 }
            listOf(
                ChartSeries("室外气温", series, Color.parseColor("#6CB8C4")),
                ChartSeries("函数目标", mappedTargets, Color.parseColor("#E67A68"))
            )
        }
        chartWeatherMini.setSeries(weatherCurves)
        chartWeatherFull.setSeries(weatherCurves)
        tvWeatherChartHeader.text = "后台气温采集曲线（已存 ${series.size} 条 · 低功耗 JobScheduler）"

        val hourly = prefs.hourlyHistoryMap()
        if (hourly.isEmpty()) {
            tvHourlyHistoryList.text = "暂无历史采样，连接网络后将自动在后台低功耗采集。"
        } else {
            tvHourlyHistoryList.text = hourly.entries.joinToString("   |   ") { (h, t) ->
                val targetStr = WarmingPolicy.computeWeatherTargetCelsius(t)?.let {
                    String.format(Locale.US, "目标%.1f°", it)
                } ?: "暂停"
                String.format(Locale.US, "%02d时: %.1f°C (%s)", h, t, targetStr)
            }
        }
    }

    private fun refreshWeatherIfPermitted() {
        if (hasLocationPermission()) {
            refreshWeather()
        }
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    private fun getCoarseLocation(): Location? {
        if (!hasLocationPermission()) return null
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val providers = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            LocationManager.GPS_PROVIDER
        )
        for (p in providers) {
            try {
                val loc = lm.getLastKnownLocation(p)
                if (loc != null) return loc
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun refreshWeather() {
        val loc = getCoarseLocation()
        if (loc == null) {
            updateWeatherViews()
            updateSliderLabel()
            renderSnapshot(WarmerStateBus.state.value)
            return
        }
        tvWeatherSourceTag.text = "更新中..."
        lifecycleScope.launch {
            val temp = weatherRepo.fetchCurrentTempCelsius(loc.latitude, loc.longitude)
            if (temp != null) {
                prefs.recordWeatherSample(temp)
                if (prefs.autoWeatherEnabled) {
                    setSliderSafe(prefs.effectiveTargetC())
                }
            }
            updateWeatherViews()
            updateSliderLabel()
            renderSnapshot(WarmerStateBus.state.value)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }
}
