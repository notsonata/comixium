package com.notsonata.comixium.backup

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
 * Automatic backups ([Backups]): Android runs this about as often as set, when the battery isn't
 * low, batched with other apps' background work. It needs no connection: offline, the backup
 * carries the comix follow list kept from the last time comix answered.
 */
class BackupJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as? ComixiumApplication ?: return false
        work = scope.launch {
            try {
                runCatching { app.backups.runDue() }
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
        private const val JOB_ID = 4202

        fun sync(context: Context, on: Boolean, hours: Int) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (!on) { js.cancel(JOB_ID); return }
            val interval = hours * 60 * 60 * 1000L
            val current = js.getPendingJob(JOB_ID)
            if (current != null && current.intervalMillis == interval) return // keep its timer
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, BackupJob::class.java))
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .setPeriodic(interval, interval / 4)
                .build()
            runCatching { js.schedule(job) }
        }
    }
}
