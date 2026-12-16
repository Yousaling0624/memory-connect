package com.memory.connect.sync

import android.app.job.JobParameters
import android.app.job.JobService
import com.memory.connect.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class MemorySyncJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val graph = AppGraph.from(this)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                graph.sync.sync(SyncTrigger.PERIODIC)
            } catch (_: Throwable) {
                // Sync failures are persisted in preferences and surfaced in Settings.
            } finally {
                if (jobs.remove(params.jobId) != null) {
                    jobFinished(params, false)
                }
            }
        }
        jobs[params.jobId] = job
        job.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
