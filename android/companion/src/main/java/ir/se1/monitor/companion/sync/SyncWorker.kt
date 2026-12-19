package ir.se1.monitor.companion.sync

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/** Background sync used by WorkManager (periodic all-servers, watch-triggered, widget SYNC). */
class SyncWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {
    override fun doWork(): Result {
        val serverId = inputData.getString(KEY_SERVER_ID)
        if (!serverId.isNullOrBlank()) {
            val outcome = SyncManager.syncServer(applicationContext, serverId)
            return when {
                outcome.success -> Result.success()
                outcome.retryable -> Result.retry()
                else -> Result.failure()
            }
        }
        val all = SyncManager.syncAll(applicationContext)
        if (all.allSuccess) return Result.success()
        return if (all.outcomes.values.any { it.retryable }) Result.retry() else Result.failure()
    }

    companion object {
        const val KEY_SERVER_ID = "server_id"
    }
}
