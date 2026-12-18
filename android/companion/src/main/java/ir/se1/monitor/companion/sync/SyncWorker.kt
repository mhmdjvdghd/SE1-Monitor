package ir.se1.monitor.companion.sync

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/** Background sync used by WorkManager (15-minute periodic and watch-triggered). */
class SyncWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {
    override fun doWork(): Result {
        val outcome = SyncManager.syncNow(applicationContext)
        return when {
            outcome.success -> Result.success()
            outcome.retryable -> Result.retry()
            else -> Result.failure()
        }
    }
}
