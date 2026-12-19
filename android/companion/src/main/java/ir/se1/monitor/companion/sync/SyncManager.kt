package ir.se1.monitor.companion.sync

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import ir.se1.monitor.companion.data.SecureTokenStore
import ir.se1.monitor.companion.data.ServerConfig
import ir.se1.monitor.companion.data.ServerRepository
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

data class ServerSyncState(
    val lastSuccessPayload: String?,
    val lastSyncMs: Long,
    val lastResult: String,
    val lastError: String,
    val lastLatencyMs: Long,
)

data class SyncAllOutcome(
    val outcomes: Map<String, SyncOutcome>,
    val message: String,
    val allSuccess: Boolean,
)

object SyncManager {
    private const val TAG = "SE1SyncManager"
    private const val PHONE_PREFS = "se1_monitor_phone"
    private const val FIELD_PAYLOAD = "last_success_payload"
    private const val FIELD_SYNC_MS = "last_sync_ms"
    private const val FIELD_RESULT = "last_result"
    private const val FIELD_ERROR = "last_error"
    private const val FIELD_LATENCY = "last_latency_ms"

    private fun stateKey(serverId: String, field: String): String = "server_${serverId}_$field"

    fun loadState(context: Context, serverId: String): ServerSyncState {
        val prefs = context.applicationContext.getSharedPreferences(PHONE_PREFS, Context.MODE_PRIVATE)
        migrateLegacyStateIfNeeded(prefs, serverId)
        return ServerSyncState(
            lastSuccessPayload = prefs.getString(stateKey(serverId, FIELD_PAYLOAD), null),
            lastSyncMs = prefs.getLong(stateKey(serverId, FIELD_SYNC_MS), 0L),
            lastResult = prefs.getString(stateKey(serverId, FIELD_RESULT), "never") ?: "never",
            lastError = prefs.getString(stateKey(serverId, FIELD_ERROR), "") ?: "",
            lastLatencyMs = prefs.getLong(stateKey(serverId, FIELD_LATENCY), 0L),
        )
    }

    private fun migrateLegacyStateIfNeeded(prefs: SharedPreferences, serverId: String) {
        if (serverId != ServerRepository.DEFAULT_SERVER_ID) return
        if (prefs.contains(stateKey(serverId, FIELD_RESULT)) || !prefs.contains(FIELD_RESULT)) return
        val edit = prefs.edit()
        prefs.getString(FIELD_PAYLOAD, null)?.let {
            edit.putString(stateKey(serverId, FIELD_PAYLOAD), it)
        }
        edit.putLong(stateKey(serverId, FIELD_SYNC_MS), prefs.getLong(FIELD_SYNC_MS, 0L))
        edit.putString(stateKey(serverId, FIELD_RESULT), prefs.getString(FIELD_RESULT, "never") ?: "never")
        edit.putString(stateKey(serverId, FIELD_ERROR), prefs.getString(FIELD_ERROR, "") ?: "")
        edit.putLong(stateKey(serverId, FIELD_LATENCY), prefs.getLong(FIELD_LATENCY, 0L))
        edit.apply()
    }

    fun summary(context: Context, serverId: String): MetricsSummary? =
        MetricsSummary.fromPayload(loadState(context, serverId).lastSuccessPayload)

    fun syncServer(context: Context, serverId: String): SyncOutcome {
        val appContext = context.applicationContext
        val server = ServerRepository.getServer(appContext, serverId)
            ?: return SyncOutcome(false, "Server not found", null, null, 0, retryable = false)
        val activeId = ServerRepository.activeServerId(appContext)
        return syncServerInternal(appContext, server, pushToWatch = server.id == activeId)
    }

    fun syncAll(context: Context): SyncAllOutcome {
        val appContext = context.applicationContext
        val servers = ServerRepository.loadServers(appContext)
        if (servers.isEmpty()) {
            return SyncAllOutcome(emptyMap(), "No server configured", false)
        }
        val activeId = ServerRepository.activeServerId(appContext)
        val outcomes = LinkedHashMap<String, SyncOutcome>()
        for (server in servers) {
            outcomes[server.id] = syncServerInternal(appContext, server, pushToWatch = server.id == activeId)
        }
        val online = outcomes.values.count { it.success }
        val allSuccess = online == outcomes.size
        val message = when {
            outcomes.size == 1 -> outcomes.values.first().message
            allSuccess -> "Synced ${outcomes.size} servers \u2022 all online"
            else -> "Synced ${outcomes.size} servers \u2022 $online online, ${outcomes.size - online} failed"
        }
        return SyncAllOutcome(outcomes, message, allSuccess)
    }

    private fun syncServerInternal(
        context: Context,
        server: ServerConfig,
        pushToWatch: Boolean,
    ): SyncOutcome {
        val appContext = context.applicationContext
        val settings = SettingsStore.load(appContext)
        val now = System.currentTimeMillis()
        val prefs = appContext.getSharedPreferences(PHONE_PREFS, Context.MODE_PRIVATE)
        val existing = loadState(appContext, server.id)
        val token = SecureTokenStore(appContext).getToken(server.id)

        fun fail(
            message: String,
            resultKind: String,
            retryable: Boolean,
            latencyMs: Long,
        ): SyncOutcome {
            val offlinePayload = SyncPayload.offlinePayload(
                lastSuccessPayload = existing.lastSuccessPayload,
                serverName = server.name,
                staleAfterSeconds = settings.staleAfterSeconds,
                nowMs = now,
            )
            if (pushToWatch) pushToWatch(appContext, offlinePayload)
            prefs.edit()
                .putString(stateKey(server.id, FIELD_RESULT), resultKind)
                .putString(stateKey(server.id, FIELD_ERROR), message)
                .putLong(stateKey(server.id, FIELD_LATENCY), latencyMs)
                .apply()
            Se1WidgetProvider.updateAll(appContext)
            return SyncOutcome(false, message, null, null, latencyMs, retryable)
        }

        if (token.isNullOrBlank()) {
            return fail("API token is not configured for ${server.name}", "error", retryable = false, latencyMs = 0)
        }
        MetricsFormat.validateEndpoint(server.apiUrl)?.let { error ->
            return fail(error, "error", retryable = false, latencyMs = 0)
        }

        val result = ApiClient.fetchMetrics(server.apiUrl, token)
        if (result.success && result.body != null) {
            val parsed = SyncPayload.fromApiResponse(
                apiBody = result.body,
                serverName = server.name,
                staleAfterSeconds = settings.staleAfterSeconds,
                nowMs = now,
            )
            val payload = parsed.getOrNull()
            if (payload == null) {
                val detail = parsed.exceptionOrNull()?.message ?: "invalid response"
                return fail("Invalid API response: $detail", "error", retryable = false, latencyMs = result.latencyMs)
            }
            if (pushToWatch) pushToWatch(appContext, payload)
            prefs.edit()
                .putString(stateKey(server.id, FIELD_PAYLOAD), payload)
                .putLong(stateKey(server.id, FIELD_SYNC_MS), now)
                .putString(stateKey(server.id, FIELD_RESULT), "online")
                .putString(stateKey(server.id, FIELD_ERROR), "")
                .putLong(stateKey(server.id, FIELD_LATENCY), result.latencyMs)
                .apply()
            Se1WidgetProvider.updateAll(appContext)
            return SyncOutcome(
                success = true,
                message = "Online \u2022 ${server.name} \u2022 ${result.latencyMs} ms",
                payload = payload,
                summary = MetricsSummary.fromPayload(payload),
                latencyMs = result.latencyMs,
                retryable = false,
            )
        }

        val error = result.error ?: "Request failed"
        val retryable = result.httpCode == null || result.httpCode == 429 || result.httpCode >= 500
        return fail(error, "offline", retryable, result.latencyMs)
    }

    /**
     * Pushes the active server's cached payload to the watch (used after changing the active
     * server). Call from a background executor because it may wait briefly for Data Layer.
     */
    fun pushActiveToWatch(context: Context) {
        val appContext = context.applicationContext
        val server = ServerRepository.activeServer(appContext) ?: return
        val settings = SettingsStore.load(appContext)
        val state = loadState(appContext, server.id)
        val now = System.currentTimeMillis()
        val payload = when {
            state.lastSuccessPayload.isNullOrBlank() ->
                SyncPayload.offlinePayload(null, server.name, settings.staleAfterSeconds, now)
            state.lastResult == "offline" || state.lastResult == "error" ->
                SyncPayload.offlinePayload(state.lastSuccessPayload, server.name, settings.staleAfterSeconds, now)
            else -> SyncPayload.normalizeOnlinePayload(
                state.lastSuccessPayload,
                server.name,
                settings.staleAfterSeconds,
            )
        }
        pushToWatch(appContext, payload)
    }

    /** Read-only connection test that never changes saved settings, state or the watch cache. */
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
