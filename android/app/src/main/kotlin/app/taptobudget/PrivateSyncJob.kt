package app.taptobudget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

internal class AutoSync(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("local_settings", Context.MODE_PRIVATE)

    fun enabled(): Boolean = preferences.getBoolean("auto_sync", true)

    fun eligible(): Boolean = enabled() && preferences.contains("sync_origin") &&
        preferences.contains("sync_token") && preferences.contains("sync_token_iv") &&
        !preferences.getBoolean("sync_pairing_required", false)

    fun setEnabled(enabled: Boolean) = synchronized(scheduleLock) {
        preferences.edit().putBoolean("auto_sync", enabled).apply()
        if (enabled) {
            schedule()
        } else {
            cancel()
        }
    }

    fun schedule(): Unit = synchronized(scheduleLock) {
        if (!eligible()) return
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        val service = ComponentName(app, PrivateSyncJob::class.java)
        if (scheduler.getPendingJob(PERIODIC) == null) {
            scheduler.schedule(job(PERIODIC, service).setPeriodic(POLL_INTERVAL).build())
        }
        if (scheduler.getPendingJob(QUEUED) == null) {
            scheduler.schedule(job(QUEUED, service).build())
        }
    }

    fun cancelIfIneligible(): Unit = synchronized(scheduleLock) {
        if (!eligible()) cancel()
    }

    private fun cancel() {
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        scheduler.cancel(QUEUED)
        scheduler.cancel(PERIODIC)
    }

    private fun job(id: Int, service: ComponentName): JobInfo.Builder = JobInfo.Builder(id, service)
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        .setPersisted(true)
        .setBackoffCriteria(10_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)

    private companion object {
        val scheduleLock = Any()
        const val QUEUED = 1
        const val PERIODIC = 2
        const val POLL_INTERVAL = 15 * 60 * 1000L
    }
}

class PrivateSyncJob : JobService() {
    private val main = Handler(Looper.getMainLooper())
    private val running = mutableMapOf<Int, Thread>()

    override fun onStartJob(params: JobParameters): Boolean {
        val autoSync = AutoSync(this)
        if (!autoSync.eligible()) {
            autoSync.cancelIfIneligible()
            return false
        }

        val worker = Thread({
            val current = Thread.currentThread()
            val retry = try {
                SyncClient(this).syncAutomatically { current.isInterrupted || !autoSync.eligible() }
            } catch (_: Exception) {
                true
            }
            main.post {
                if (running[params.jobId] === current) {
                    running.remove(params.jobId)
                    jobFinished(params, retry && autoSync.eligible())
                    autoSync.cancelIfIneligible()
                    sendBroadcast(Intent(MainActivity.ACTION_BUDGET_CHANGED).setPackage(packageName))
                }
            }
        }, "automatic-private-sync")
        running.put(params.jobId, worker)?.interrupt()
        worker.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.interrupt()
        return AutoSync(this).eligible()
    }

    override fun onDestroy() {
        running.values.forEach(Thread::interrupt)
        running.clear()
        super.onDestroy()
    }
}
