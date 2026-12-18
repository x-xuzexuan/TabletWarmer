package com.tabletwarmer.weather

import android.Manifest
import android.annotation.SuppressLint
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import com.tabletwarmer.core.WarmerPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Ultra-low-power periodic background job scheduled via OS JobScheduler
 * (network-connected + battery-not-low) to sample ambient temperature into 24h history.
 */
class WeatherAnalysisJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        job = scope.launch {
            try {
                val loc = getLastKnownCoarseLocation(this@WeatherAnalysisJobService)
                if (loc != null) {
                    val temp = WeatherRepository().fetchCurrentTempCelsius(loc.latitude, loc.longitude)
                    if (temp != null) {
                        WarmerPrefs(this@WeatherAnalysisJobService).recordWeatherSample(temp)
                    }
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        job?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun getLastKnownCoarseLocation(context: Context): Location? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val lm = context.getSystemService(LOCATION_SERVICE) as LocationManager
        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            try {
                val loc = lm.getLastKnownLocation(p)
                if (loc != null) return loc
            } catch (_: Exception) {
            }
        }
        return null
    }

    companion object {
        private const val JOB_ID = 2048

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JOB_SCHEDULER_SERVICE) as JobScheduler
            val existing = scheduler.getPendingJob(JOB_ID)
            if (existing != null) return
            val info = JobInfo.Builder(
                JOB_ID,
                ComponentName(context, WeatherAnalysisJobService::class.java)
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true)
                .setPeriodic(30 * 60 * 1000L)
                .setPersisted(false)
                .build()
            scheduler.schedule(info)
        }
    }
}
