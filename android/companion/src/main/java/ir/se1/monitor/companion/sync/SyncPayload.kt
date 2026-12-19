package ir.se1.monitor.companion.sync

import ir.se1.monitor.shared.MetricsFormat
import org.json.JSONObject

/** Builds the JSON payload cached and pushed to the watch via Wearable Data Layer. */
object SyncPayload {
    fun fromApiResponse(
        apiBody: String,
        serverName: String,
        staleAfterSeconds: Int,
        nowMs: Long,
    ): Result<String> {
        return try {
            val root = JSONObject(apiBody)
            val required = listOf("cpu_usage", "memory", "disk", "network", "load_average", "uptime_seconds", "timestamp")
            for (key in required) {
                if (!root.has(key) || root.isNull(key)) {
                    return Result.failure(IllegalArgumentException("missing '$key'"))
                }
            }
            if (root.optJSONObject("memory") == null ||
                root.optJSONObject("disk") == null ||
                root.optJSONObject("network") == null ||
                root.optJSONObject("load_average") == null
            ) {
                return Result.failure(IllegalArgumentException("invalid metrics object"))
            }
            if (root.optString("timestamp", "").isBlank()) {
                return Result.failure(IllegalArgumentException("empty timestamp"))
            }
            root.put("schema", 1)
            root.put("server", serverName.trim().ifBlank { root.optString("server", "SE1") })
            root.put("status", "online")
            root.put("fetched_at_ms", nowMs)
            root.put("last_sync_epoch_ms", nowMs)
            root.put("last_attempt_ms", nowMs)
            root.put("stale_after_seconds", staleAfterSeconds)
            Result.success(root.toString())
        } catch (error: Exception) {
            Result.failure(IllegalArgumentException(error.message ?: "invalid JSON"))
        }
    }

    /**
     * Keeps the last known metric values but marks the payload offline so the
     * watch shows OFFLINE immediately while preserving the last sync timestamp.
     */
    fun offlinePayload(
        lastSuccessPayload: String?,
        serverName: String,
        staleAfterSeconds: Int,
        nowMs: Long,
    ): String {
        val root = try {
            if (lastSuccessPayload.isNullOrBlank()) JSONObject() else JSONObject(lastSuccessPayload)
        } catch (_: Exception) {
            JSONObject()
        }
        root.put("schema", 1)
        root.put("server", serverName.trim().ifBlank { root.optString("server", "SE1") })
        root.put("status", "offline")
        root.put("last_attempt_ms", nowMs)
        root.put("stale_after_seconds", staleAfterSeconds)
        if (!root.has("fetched_at_ms")) root.put("fetched_at_ms", 0L)
        if (!root.has("last_sync_epoch_ms")) {
            root.put("last_sync_epoch_ms", root.optLong("fetched_at_ms", 0L))
        }
        return root.toString()
    }

    /** Keeps cached metrics but refreshes display metadata (server name, stale threshold). */
    fun normalizeOnlinePayload(
        payload: String,
        serverName: String,
        staleAfterSeconds: Int,
    ): String {
        val root = try {
            JSONObject(payload)
        } catch (_: Exception) {
            return payload
        }
        root.put("server", serverName.trim().ifBlank { root.optString("server", "SE1") })
        root.put("stale_after_seconds", staleAfterSeconds)
        return root.toString()
    }

    fun serverNameFrom(payload: String?): String =
        if (payload.isNullOrBlank()) MetricsFormat.DEFAULT_SERVER_NAME else {
            try {
                JSONObject(payload).optString("server", MetricsFormat.DEFAULT_SERVER_NAME)
            } catch (_: Exception) {
                MetricsFormat.DEFAULT_SERVER_NAME
            }
        }
}
