package ir.se1.monitor.companion.data

import android.content.Context
import ir.se1.monitor.shared.MetricsFormat

data class AppSettings(
    val serverName: String = MetricsFormat.DEFAULT_SERVER_NAME,
    val apiUrl: String = MetricsFormat.DEFAULT_API_URL,
    val refreshSeconds: Int = MetricsFormat.DEFAULT_REFRESH_SECONDS,
    val staleAfterSeconds: Int = MetricsFormat.DEFAULT_STALE_SECONDS,
)

object SettingsStore {
    val refreshOptions: List<Int> = listOf(10, 30, 60)
    val staleOptions: List<Int> = listOf(60, 120, 300, 900)

    fun load(context: Context): AppSettings {
        val prefs = context.getSharedPreferences(MetricsFormat.SETTINGS_PREFS, Context.MODE_PRIVATE)
        val refresh = prefs.getInt(MetricsFormat.PREF_REFRESH_SECONDS, MetricsFormat.DEFAULT_REFRESH_SECONDS)
        val stale = prefs.getInt(MetricsFormat.PREF_STALE_SECONDS, MetricsFormat.DEFAULT_STALE_SECONDS)
        return AppSettings(
            serverName = prefs.getString(MetricsFormat.PREF_SERVER_NAME, null)
                ?.trim()
                ?.ifBlank { MetricsFormat.DEFAULT_SERVER_NAME }
                ?: MetricsFormat.DEFAULT_SERVER_NAME,
            apiUrl = prefs.getString(MetricsFormat.PREF_API_URL, null)
                ?.trim()
                ?.ifBlank { MetricsFormat.DEFAULT_API_URL }
                ?: MetricsFormat.DEFAULT_API_URL,
            refreshSeconds = if (refresh in refreshOptions) refresh else MetricsFormat.DEFAULT_REFRESH_SECONDS,
            staleAfterSeconds = if (stale in staleOptions) stale else MetricsFormat.DEFAULT_STALE_SECONDS,
        )
    }

    fun save(context: Context, settings: AppSettings) {
        context.getSharedPreferences(MetricsFormat.SETTINGS_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(MetricsFormat.PREF_SERVER_NAME, settings.serverName.trim().ifBlank { MetricsFormat.DEFAULT_SERVER_NAME })
            .putString(MetricsFormat.PREF_API_URL, MetricsFormat.normalizeEndpoint(settings.apiUrl))
            .putInt(MetricsFormat.PREF_REFRESH_SECONDS, settings.refreshSeconds)
            .putInt(MetricsFormat.PREF_STALE_SECONDS, settings.staleAfterSeconds)
            .apply()
    }
}
