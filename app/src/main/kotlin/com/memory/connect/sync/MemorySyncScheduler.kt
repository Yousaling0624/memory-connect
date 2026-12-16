package com.memory.connect.sync

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import com.memory.connect.data.SyncConfig

object MemorySyncScheduler {
    private const val JOB_ID = 0x4D454D

    fun apply(context: Context, config: SyncConfig): Boolean {
        val appContext = context.applicationContext
        val scheduler = appContext.getSystemService(JobScheduler::class.java) ?: return false
        if (!config.enabled) {
            scheduler.cancel(JOB_ID)
            return true
        }
        val normalized = config.normalized()
        val job = JobInfo.Builder(
            JOB_ID,
            ComponentName(appContext, MemorySyncJobService::class.java),
        )
            .setPersisted(true)
            .setPeriodic(normalized.intervalMinutes * 60_000L)
            .build()
        return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
    }
}
