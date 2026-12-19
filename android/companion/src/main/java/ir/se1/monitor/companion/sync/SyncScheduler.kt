package ir.se1.monitor.companion.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import ir.se1.monitor.shared.MetricsFormat
import java.util.concurrent.TimeUnit

object SyncScheduler {
    private fun constraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    /**
     * Background refresh is intentionally capped at WorkManager's 15-minute
     * periodic minimum. The 10-second loop only runs while the phone activity
     * is visible. The watch app and per-server widgets can trigger one-shot syncs.
     */
    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInitialDelay(1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                MetricsFormat.WORK_NAME_PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
    }

    fun enqueueImmediate(context: Context, serverId: String? = null) {
        val input = Data.Builder().apply {
            if (!serverId.isNullOrBlank()) putString(SyncWorker.KEY_SERVER_ID, serverId)
        }.build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints())
            .setInputData(input)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val workName = if (serverId.isNullOrBlank()) {
            MetricsFormat.WORK_NAME_IMMEDIATE
        } else {
            "${MetricsFormat.WORK_NAME_IMMEDIATE}_$serverId"
        }
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                workName,
                ExistingWorkPolicy.KEEP,
                request,
            )
    }
}
