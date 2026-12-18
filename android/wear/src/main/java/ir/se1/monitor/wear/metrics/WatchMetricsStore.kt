package ir.se1.monitor.wear.metrics

import android.content.Context
import ir.se1.monitor.shared.MetricsFormat

object WatchMetricsStore {
    private const val MAX_PAYLOAD_CHARS = 32_768

    fun load(context: Context): MetricsSnapshot {
        val prefs = context.getSharedPreferences(MetricsFormat.WATCH_PREFS, Context.MODE_PRIVATE)
        return MetricsSnapshot.parse(prefs.getString(MetricsFormat.PREF_LATEST_PAYLOAD, null))
    }

    fun savePayload(context: Context, payload: String): Boolean {
        if (payload.isBlank() || payload.length > MAX_PAYLOAD_CHARS) return false
        if (!payload.trimStart().startsWith("{")) return false
        val prefs = context.getSharedPreferences(MetricsFormat.WATCH_PREFS, Context.MODE_PRIVATE)
        return prefs.edit().putString(MetricsFormat.PREF_LATEST_PAYLOAD, payload).commit()
    }
}
