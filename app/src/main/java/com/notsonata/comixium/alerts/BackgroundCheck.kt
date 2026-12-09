package com.notsonata.comixium.alerts

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.notsonata.comixium.ComixiumApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The periodic check behind notifications: new chapters of followed series (every few hours, as
 * set) and app updates (at most every few hours, notified once per build). Android's JobScheduler
 * runs it on any connection when the battery isn't low, batched with other apps' background work;
 * nothing stays running in between.
 */
class BackgroundCheck : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as? ComixiumApplication ?: return false
        work = scope.launch {
            try {
                val engine = app.engine
                if (app.alerts.enabled && engine.lastSignedIn && Notify.allowed(this@BackgroundCheck)) {
                    runCatching {
                        engine.siteData.awaitOn(null, engine.domain)
                        Notify.chapters(this@BackgroundCheck, app.alerts.check(engine.domain))
                    }
                }
                if (app.updater.checkEnabled) {
                    runCatching { app.updater.check() }.getOrNull()?.let { r ->
                        if (app.updater.markNotified(r)) Notify.update(this@BackgroundCheck, r)
                    }
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true // try again later
    }

    companion object {
        private const val JOB_ID = 4201

        /** Schedules the check to match the settings (or cancels it when nothing needs it). */
        fun sync(context: Context, alertsOn: Boolean, alertHours: Int, updatesOn: Boolean) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            val hours = when {
                alertsOn -> alertHours
                updatesOn -> UPDATE_ONLY_HOURS
                else -> { js.cancel(JOB_ID); return }
            }
            val interval = hours * 60 * 60 * 1000L
            val current = js.getPendingJob(JOB_ID)
            if (current != null && current.intervalMillis == interval) return // keep its timer
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, BackgroundCheck::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .setPeriodic(interval, interval / 4)
                .build()
            runCatching { js.schedule(job) }
        }

        private const val UPDATE_ONLY_HOURS = 12
    }
}
