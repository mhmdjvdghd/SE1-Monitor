package ir.se1.monitor.companion.sync

import org.json.JSONObject

/** Lightweight summary parsed from a cached payload for the phone UI. */
data class MetricsSummary(
    val server: String,
    val cpuPercent: Double,
    val load1: Double,
    val ramPercent: Double,
    val memUsedMb: Long,
    val memTotalMb: Long,
    val diskPercent: Double,
    val diskUsedGb: Double,
    val diskTotalGb: Double,
    val diskAvailableGb: Double,
    val uploadBytesPerSec: Long,
    val downloadBytesPerSec: Long,
    val uptimeSeconds: Long,
    val timestamp: String,
) {
    companion object {
        fun fromPayload(payload: String?): MetricsSummary? {
            if (payload.isNullOrBlank()) return null
            return try {
                val root = JSONObject(payload)
                val memory = root.optJSONObject("memory") ?: JSONObject()
                val disk = root.optJSONObject("disk") ?: JSONObject()
                val network = root.optJSONObject("network") ?: JSONObject()
                val load = root.optJSONObject("load_average") ?: JSONObject()
                MetricsSummary(
                    server = root.optString("server", "SE1"),
                    cpuPercent = root.optDouble("cpu_usage", 0.0),
                    load1 = load.optDouble("1m", 0.0),
                    ramPercent = memory.optDouble("usage_percent", 0.0),
                    memUsedMb = memory.optLong("used_mb", 0L),
                    memTotalMb = memory.optLong("total_mb", 0L),
                    diskPercent = disk.optDouble("usage_percent", 0.0),
                    diskUsedGb = disk.optDouble("used_gb", 0.0),
                    diskTotalGb = disk.optDouble("total_gb", 0.0),
                    diskAvailableGb = disk.optDouble("available_gb", 0.0),
                    uploadBytesPerSec = network.optLong("upload_bytes_per_sec", 0L),
                    downloadBytesPerSec = network.optLong("download_bytes_per_sec", 0L),
                    uptimeSeconds = root.optLong("uptime_seconds", 0L),
                    timestamp = root.optString("timestamp", ""),
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
