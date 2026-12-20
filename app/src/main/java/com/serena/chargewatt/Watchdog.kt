package com.serena.chargewatt

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * Safety net for "always on": a system job, about every 15 minutes, that restarts the
 * monitor if it has been stopped (seen on the Fold 8: after an app update Samsung sometimes
 * never delivered MY_PACKAGE_REPLACED). Starting a foreground service from the background is
 * allowed here because ChargeWatt's battery use is set to Unrestricted.
 */
class Watchdog : JobService() {
    companion object {
        private const val JOB_ID = 1

        /** Schedules the job once; later calls leave the existing schedule alone. */
        fun schedule(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(c, Watchdog::class.java))
                .setPeriodic(15 * 60_000L)
                .setPersisted(true) // survives reboots
                .build()
            runCatching { js.schedule(job) }
                .onFailure { Log.w("ChargeWatt", "watchdog: couldn't schedule", it) }
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        if (Prefs.enabled(this) && !ChargeMonitorService.running) {
            Log.i("ChargeWatt", "watchdog: monitor wasn't running, restarting")
            runCatching { ChargeMonitorService.start(this) }
                .onFailure { Log.w("ChargeWatt", "watchdog: couldn't start the monitor", it) }
        }
        return false // done; nothing left running for this job
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}
