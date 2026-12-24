package com.thelab.claude

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

// Android remembers waiting jobs by these numbers, also across updates. Never reuse one for something else.
private const val SOON = 4101
private const val REGULAR = 4102

/** Android starts this when there is a connection, even if the app is closed. */
class SyncJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        if (params.jobId == SOON) Requests.started()
        running[params.jobId] = scope.launch {
            var done = false
            try {
                do done = ClaudeSync.of(this@SyncJob).run() while (params.jobId == SOON && Requests.goOn(done))
            } finally {
                // If Android stopped this job, it already knows to try again.
                jobFinished(params, !done)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        if (params.jobId == SOON) Requests.stopped()
        return true
    }

    override fun onDestroy() = scope.cancel()
}

/**
 * Android still lists a job for a moment after its work is done. Without this, something logged in that moment
 * would look covered by the job, and wait for the next regular sync.
 */
internal object Requests {
    private var running = false
    private var again = false
    private var justEnded = false

    @Synchronized
    fun started() {
        running = true
        again = false
        justEnded = false
    }

    /** Whether something was asked for since the last pass began. If not, the job is over. */
    @Synchronized
    fun goOn(done: Boolean): Boolean {
        val more = done && again
        again = false
        running = more
        justEnded = !more
        return more
    }

    /** Android stopped the job, and starts it again later. */
    @Synchronized
    fun stopped() {
        running = false
        justEnded = false
    }

    /** Whether a new job is needed. */
    @Synchronized
    fun ask(isListed: Boolean): Boolean {
        if (running) again = true
        val needed = !running && (!isListed || justEnded)
        if (needed) justEnded = false
        return needed
    }
}

internal class SyncJobs(private val app: Context) : SyncSchedule {
    private val jobs = app.getSystemService(JobScheduler::class.java)

    private fun job(id: Int) = JobInfo.Builder(id, ComponentName(app, SyncJob::class.java))
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        .setBackoffCriteria(TimeUnit.MINUTES.toMillis(1), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
        .setPersisted(true)

    override fun soon() {
        // One that is waiting or running covers this too. Replacing it would stop it halfway.
        if (!Requests.ask(isListed = jobs.getPendingJob(SOON) != null)) return
        // The short wait lets a whole meal go in one sync.
        jobs.schedule(job(SOON).setMinimumLatency(TimeUnit.SECONDS.toMillis(30)).build())
    }

    override fun regularly() {
        if (jobs.getPendingJob(REGULAR) != null) return // Starting over at every app start would keep pushing it back.
        jobs.schedule(job(REGULAR).setPeriodic(TimeUnit.HOURS.toMillis(6)).build())
    }

    override fun stop() {
        jobs.cancel(SOON)
        jobs.cancel(REGULAR)
    }
}
