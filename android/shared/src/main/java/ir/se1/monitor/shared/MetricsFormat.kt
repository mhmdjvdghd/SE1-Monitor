package ir.se1.monitor.shared

import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Shared constants and formatting helpers used by both the phone companion and
 * the Wear OS companion/complication app. Keep this module free of Android APIs
 * so it can also be unit-tested on the JVM.
 */
object MetricsFormat {
    const val DATA_PATH = "/se1_monitor/metrics"
    const val REQUEST_SYNC_PATH = "/se1_monitor/request_sync"
    const val KEY_PAYLOAD = "payload"

    const val WATCH_PREFS = "se1_monitor_watch"
    const val PREF_LATEST_PAYLOAD = "latest_payload"
    const val PREF_LAST_REQUEST_MS = "last_sync_request_ms"

    const val SETTINGS_PREFS = "se1_monitor_settings"
    const val PREF_SERVER_NAME = "server_name"
    const val PREF_API_URL = "api_url"
    const val PREF_REFRESH_SECONDS = "refresh_seconds"
    const val PREF_STALE_SECONDS = "stale_after_seconds"

    const val DEFAULT_SERVER_NAME = "SE1"
    const val DEFAULT_API_URL = "https://se1-monitor.146-19-248-163.sslip.io/api/v1/metrics"
    const val DEFAULT_REFRESH_SECONDS = 10
    const val DEFAULT_STALE_SECONDS = 120

    const val WORK_NAME_PERIODIC = "se1_monitor_periodic_sync"
    const val WORK_NAME_IMMEDIATE = "se1_monitor_immediate_sync"

    const val CAPABILITY_PHONE = "se1_monitor_phone"

    fun formatUptime(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0)
        val days = safe / 86_400
        val hours = (safe % 86_400) / 3_600
        val minutes = (safe % 3_600) / 60
        return when {
            days > 0 -> String.format(Locale.US, "%dd %02dh", days, hours)
            hours > 0 -> String.format(Locale.US, "%dh %02dm", hours, minutes)
            else -> String.format(Locale.US, "%dm", minutes)
        }
    }

    fun formatPercent(value: Double): String {
        val clamped = value.coerceIn(0.0, 100.0)
        return "${clamped.roundToInt()}%"
    }

    /** Compact speed label for the small watch face row, e.g. 120K, 1.2M. */
    fun formatSpeed(bytesPerSecond: Long): String {
        val safe = bytesPerSecond.coerceAtLeast(0)
        return when {
            safe >= 1_048_576L -> String.format(Locale.US, "%.1fM", safe / 1_048_576.0)
            safe >= 1_024L -> "${safe / 1_024L}K"
            else -> "${safe}B"
        }
    }

    fun formatSpeedPair(uploadBytesPerSecond: Long, downloadBytesPerSecond: Long): String =
        "\u2191${formatSpeed(uploadBytesPerSecond)} \u2193${formatSpeed(downloadBytesPerSecond)}"

    fun formatMemory(usedMb: Long, totalMb: Long): String = "$usedMb / $totalMb MB"

    fun formatSyncClock(
        lastSyncEpochMs: Long,
        nowEpochMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        if (lastSyncEpochMs <= 0L) return "NEVER"
        val pattern = if (nowEpochMs - lastSyncEpochMs > 86_400_000L) "dd/MM HH:mm" else "HH:mm:ss"
        val formatter = SimpleDateFormat(pattern, Locale.US)
        formatter.timeZone = timeZone
        return formatter.format(Date(lastSyncEpochMs))
    }

    fun formatTimestamp(
        epochMs: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        if (epochMs <= 0L) return "Never"
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        formatter.timeZone = timeZone
        return formatter.format(Date(epochMs))
    }

    fun formatIsoTimestamp(epochMs: Long): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        formatter.timeZone = TimeZone.getTimeZone("UTC")
        return formatter.format(Date(epochMs))
    }

    /**
     * Endpoints must be HTTPS. Plain HTTP is rejected so the API token is never
     * sent in clear text.
     */
    fun validateEndpoint(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "API endpoint is required"
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return "API endpoint is not a valid URL"
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return "API endpoint must use https://"
        }
        if (uri.host.isNullOrBlank()) return "API endpoint must include a host"
        return null
    }

    fun normalizeEndpoint(raw: String): String = raw.trim()
}
