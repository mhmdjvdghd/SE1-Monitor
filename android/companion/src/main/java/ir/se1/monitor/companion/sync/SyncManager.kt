package ir.se1.monitor.companion.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import ir.se1.monitor.companion.data.SecureTokenStore
import ir.se1.monitor.companion.data.SettingsStore
import ir.se1.monitor.companion.network.ApiClient
import ir.se1.monitor.companion.widget.Se1WidgetProvider
import ir.se1.monitor.shared.MetricsFormat
import java.util.concurrent.TimeUnit

data class SyncOutcome(
    val success: Boolean,
    val message: String,
    val payload: String?,
    val summary: MetricsSummary?,
    val latencyMs: Long,
    val retryable: Boolean,
)

data class SyncState(
    val lastSuccessPayload: String?,
    val lastSyncMs: Long,
    val lastResult: String,
    val lastError: String,
    val lastLatencyMs: Long,
)

object SyncManager {
    private const val TAG = "SE1SyncManager"
    private const val PHONE_PREFS = "se1_monitor_phone"
    const val PREF_LAST_SUCCESS_PAYLOAD = "last_success_payload"
    const val PREF_LAST_SYNC_MS = "last_sync_ms"
    const val PREF_LAST_RESULT = "last_result"
    const val PREF_LAST_ERROR = "last_error"
    const val PREF_LAST_LATENCY_MS = "last_latency_ms"

    fun loadState(context: Context): SyncState {
        val prefs = context.getSharedPreferences(PHONE_PREFS, Context.MODE_PRIVATE)
        return SyncState(
            lastSuccessPayload = prefs.getString(PREF_LAST_SUCCESS_PAYLOAD, null),
            lastSyncMs = prefs.getLong(PREF_LAST_SYNC_MS, 0L),
            lastResult = prefs.getString(PREF_LAST_RESULT, "never") ?: "never",
            lastError = prefs.getString(PREF_LAST_ERROR, "") ?: "",
            lastLatencyMs = prefs.getLong(PREF_LAST_LATENCY_MS, 0L),
        )
    }

    fun summary(context: Context): MetricsSummary? =
        MetricsSummary.fromPayload(loadState(context).lastSuccessPayload)

    fun syncNow(context: Context): SyncOutcome {
        val appContext = context.applicationContext
        val settings = SettingsStore.load(appContext)
        val token = SecureTokenStore(appContext).getToken()
        if (token.isNullOrBlank()) {
            return SyncOutcome(false, "API token is not configured", null, null, 0, retryable = false)
        }
        MetricsFormat.validateEndpoint(settings.apiUrl)?.let { error ->
            return SyncOutcome(false, error, null, null, 0, retryable = false)
        }

        val result = ApiClient.fetchMetrics(settings.apiUrl, token)
        val now = System.currentTimeMillis()
        val prefs = appContext.getSharedPreferences(PHONE_PREFS, Context.MODE_PRIVATE)
        val previousPayload = prefs.getString(PREF_LAST_SUCCESS_PAYLOAD, null)

        if (result.success && result.body != null) {
            val parsed = SyncPayload.fromApiResponse(
                apiBody = result.body,
                serverName = settings.serverName,
                staleAfterSeconds = settings.staleAfterSeconds,
                nowMs = now,
            )
            val payload = parsed.getOrNull()
            if (payload == null) {
                val detail = parsed.exceptionOrNull()?.message ?: "invalid response"
                val error = "Invalid API response: $detail"
                pushOfflinePayload(
                    appContext,
                    SyncPayload.offlinePayload(previousPayload, settings.serverName, settings.staleAfterSeconds, now),
                )
                prefs.edit()
                    .putString(PREF_LAST_RESULT, "error")
                    .putString(PREF_LAST_ERROR, error)
                    .putLong(PREF_LAST_LATENCY_MS, result.latencyMs)
                    .apply()
                Se1WidgetProvider.updateAll(appContext)
                return SyncOutcome(false, error, null, null, result.latencyMs, retryable = false)
            }
            pushToWatch(appContext, payload)
            prefs.edit()
                .putString(PREF_LAST_SUCCESS_PAYLOAD, payload)
                .putLong(PREF_LAST_SYNC_MS, now)
                .putString(PREF_LAST_RESULT, "online")
                .putString(PREF_LAST_ERROR, "")
                .putLong(PREF_LAST_LATENCY_MS, result.latencyMs)
                .apply()
            Se1WidgetProvider.updateAll(appContext)
            return SyncOutcome(
                success = true,
                message = "Online \u2022 ${result.latencyMs} ms",
                payload = payload,
                summary = MetricsSummary.fromPayload(payload),
                latencyMs = result.latencyMs,
                retryable = false,
            )
        }

        val error = result.error ?: "Request failed"
        val offlinePayload = SyncPayload.offlinePayload(
            lastSuccessPayload = previousPayload,
            serverName = settings.serverName,
            staleAfterSeconds = settings.staleAfterSeconds,
            nowMs = now,
        )
        pushOfflinePayload(appContext, offlinePayload)
        prefs.edit()
            .putString(PREF_LAST_RESULT, "offline")
            .putString(PREF_LAST_ERROR, error)
            .putLong(PREF_LAST_LATENCY_MS, result.latencyMs)
            .apply()
        Se1WidgetProvider.updateAll(appContext)
        val retryable = result.httpCode == null || result.httpCode == 429 || result.httpCode >= 500
        return SyncOutcome(false, error, null, null, result.latencyMs, retryable)
    }

    /** Read-only connection test that never changes saved settings or the watch cache. */
    fun testConnection(
        apiUrl: String,
        token: String,
        serverName: String,
        staleAfterSeconds: Int,
    ): SyncOutcome {
        MetricsFormat.validateEndpoint(apiUrl)?.let { error ->
            return SyncOutcome(false, error, null, null, 0, retryable = false)
        }
        if (token.isBlank()) {
            return SyncOutcome(false, "API token is empty", null, null, 0, retryable = false)
        }
        val result = ApiClient.fetchMetrics(apiUrl, token)
        if (!result.success || result.body == null) {
            return SyncOutcome(
                false,
                result.error ?: "Connection failed",
                null,
                null,
                result.latencyMs,
                retryable = false,
            )
        }
        val parsed = SyncPayload.fromApiResponse(
            apiBody = result.body,
            serverName = serverName,
            staleAfterSeconds = staleAfterSeconds,
            nowMs = System.currentTimeMillis(),
        )
        val payload = parsed.getOrNull()
            ?: return SyncOutcome(
                false,
                "Unexpected API response: ${parsed.exceptionOrNull()?.message ?: "invalid payload"}",
                null,
                null,
                result.latencyMs,
                retryable = false,
            )
        val summary = MetricsSummary.fromPayload(payload)
        val message = buildString {
            append("Connected \u2022 HTTP ${result.httpCode} \u2022 ${result.latencyMs} ms")
            if (summary != null) {
                append(" \u2022 CPU ${MetricsFormat.formatPercent(summary.cpuPercent)}")
                append(" \u2022 RAM ${MetricsFormat.formatPercent(summary.ramPercent)}")
                append(" \u2022 DISK ${MetricsFormat.formatPercent(summary.diskPercent)}")
            }
        }
        return SyncOutcome(true, message, payload, summary, result.latencyMs, retryable = false)
    }

    private fun pushOfflinePayload(context: Context, payload: String) {
        pushToWatch(context, payload)
    }

    private fun pushToWatch(context: Context, payload: String) {
        try {
            val request = PutDataMapRequest.create(MetricsFormat.DATA_PATH).apply {
                dataMap.putString(MetricsFormat.KEY_PAYLOAD, payload)
                dataMap.putLong("updated_at_ms", System.currentTimeMillis())
            }.asPutDataRequest()
            Tasks.await(
                Wearable.getDataClient(context).putDataItem(request),
                15,
                TimeUnit.SECONDS,
            )
        } catch (error: Exception) {
            // Server sync still succeeds if the watch is disconnected; Data Layer
            // will deliver the most recent item once the watch reconnects.
            Log.w(TAG, "Watch DataItem push failed: ${error.message}")
        }
    }
}
