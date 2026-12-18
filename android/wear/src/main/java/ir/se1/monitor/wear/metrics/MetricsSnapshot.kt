package ir.se1.monitor.wear.metrics

import ir.se1.monitor.shared.MetricsFormat
import org.json.JSONObject

/**
 * Immutable snapshot of the monitoring payload cached on the watch.
 * Parsed from the JSON pushed by the phone companion over Wearable Data Layer.
 */
data class MetricsSnapshot(
    val payloadPresent: Boolean,
    val serverName: String,
    val statusOnline: Boolean,
    val fetchedAtMs: Long,
    val staleAfterSeconds: Int,
    val lastSyncMs: Long,
    val cpuPercent: Double,
    val ramPercent: Double,
    val diskPercent: Double,
    val memUsedMb: Long,
    val memTotalMb: Long,
    val diskUsedGb: Double,
    val diskTotalGb: Double,
    val diskAvailableGb: Double,
    val uploadBytesPerSec: Long,
    val downloadBytesPerSec: Long,
    val uptimeSeconds: Long,
    val load1: Double,
) {
    enum class ServerState(val wireText: String) {
        ONLINE("ONLINE"),
        STALE("STALE"),
        OFFLINE("OFFLINE"),
        NO_DATA("NO DATA"),
    }

    val hasMetrics: Boolean get() = lastSyncMs > 0L

    fun state(nowMs: Long = System.currentTimeMillis()): ServerState {
        if (!payloadPresent) return ServerState.NO_DATA
        if (!statusOnline) return ServerState.OFFLINE
        if (fetchedAtMs <= 0L) return ServerState.STALE
        val age = nowMs - fetchedAtMs
        return if (age > staleAfterSeconds * 1000L) ServerState.STALE else ServerState.ONLINE
    }

    /** Value consumed by the WFF status slot: 1.0 online, 0.5 stale, 0.0 offline/no data. */
    fun stateRangeValue(nowMs: Long = System.currentTimeMillis()): Float =
        when (state(nowMs)) {
            ServerState.ONLINE -> 1.0f
            ServerState.STALE -> 0.5f
            ServerState.OFFLINE, ServerState.NO_DATA -> 0.0f
        }

    companion object {
        fun empty(): MetricsSnapshot = MetricsSnapshot(
            payloadPresent = false,
            serverName = MetricsFormat.DEFAULT_SERVER_NAME,
            statusOnline = false,
            fetchedAtMs = 0L,
            staleAfterSeconds = MetricsFormat.DEFAULT_STALE_SECONDS,
            lastSyncMs = 0L,
            cpuPercent = 0.0,
            ramPercent = 0.0,
            diskPercent = 0.0,
            memUsedMb = 0L,
            memTotalMb = 0L,
            diskUsedGb = 0.0,
            diskTotalGb = 0.0,
            diskAvailableGb = 0.0,
            uploadBytesPerSec = 0L,
            downloadBytesPerSec = 0L,
            uptimeSeconds = 0L,
            load1 = 0.0,
        )

        fun preview(): MetricsSnapshot = MetricsSnapshot(
            payloadPresent = true,
            serverName = "SE1",
            statusOnline = true,
            fetchedAtMs = System.currentTimeMillis(),
            staleAfterSeconds = MetricsFormat.DEFAULT_STALE_SECONDS,
            lastSyncMs = System.currentTimeMillis(),
            cpuPercent = 24.0,
            ramPercent = 68.0,
            diskPercent = 42.0,
            memUsedMb = 1320,
            memTotalMb = 2048,
            diskUsedGb = 18.2,
            diskTotalGb = 40.0,
            diskAvailableGb = 21.8,
            uploadBytesPerSec = 123_000,
            downloadBytesPerSec = 870_400,
            uptimeSeconds = 12L * 86_400 + 8L * 3_600,
            load1 = 0.35,
        )

        fun parse(payload: String?): MetricsSnapshot {
            if (payload.isNullOrBlank()) return empty()
            return try {
                val root = JSONObject(payload)
                val memory = root.optJSONObject("memory") ?: JSONObject()
                val disk = root.optJSONObject("disk") ?: JSONObject()
                val network = root.optJSONObject("network") ?: JSONObject()
                val load = root.optJSONObject("load_average") ?: JSONObject()
                val fetched = root.optLong("fetched_at_ms", 0L)
                val lastSync = root.optLong("last_sync_epoch_ms", fetched)
                MetricsSnapshot(
                    payloadPresent = true,
                    serverName = root.optString("server", MetricsFormat.DEFAULT_SERVER_NAME)
                        .ifBlank { MetricsFormat.DEFAULT_SERVER_NAME },
                    statusOnline = root.optString("status", "offline") != "offline",
                    fetchedAtMs = fetched,
                    staleAfterSeconds = root.optInt(
                        "stale_after_seconds",
                        MetricsFormat.DEFAULT_STALE_SECONDS,
                    ).coerceAtLeast(10),
                    lastSyncMs = lastSync,
                    cpuPercent = root.optDouble("cpu_usage", 0.0).finiteOrZero(),
                    ramPercent = memory.optDouble("usage_percent", 0.0).finiteOrZero(),
                    diskPercent = disk.optDouble("usage_percent", 0.0).finiteOrZero(),
                    memUsedMb = memory.optLong("used_mb", 0L),
                    memTotalMb = memory.optLong("total_mb", 0L),
                    diskUsedGb = disk.optDouble("used_gb", 0.0).finiteOrZero(),
                    diskTotalGb = disk.optDouble("total_gb", 0.0).finiteOrZero(),
                    diskAvailableGb = disk.optDouble("available_gb", 0.0).finiteOrZero(),
                    uploadBytesPerSec = network.optLong("upload_bytes_per_sec", 0L),
                    downloadBytesPerSec = network.optLong("download_bytes_per_sec", 0L),
                    uptimeSeconds = root.optLong("uptime_seconds", 0L),
                    load1 = load.optDouble("1m", 0.0).finiteOrZero(),
                )
            } catch (_: Exception) {
                empty()
            }
        }

        private fun Double.finiteOrZero(): Double = if (isFinite()) this else 0.0
    }
}
