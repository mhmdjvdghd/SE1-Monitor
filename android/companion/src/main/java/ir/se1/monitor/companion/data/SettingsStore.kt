package ir.se1.monitor.companion.data

import android.content.Context
import ir.se1.monitor.shared.MetricsFormat

/** Global display/refresh settings shared by all configured servers. */
data class AppSettings(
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
            refreshSeconds = if (refresh in refreshOptions) refresh else MetricsFormat.DEFAULT_REFRESH_SECONDS,
            staleAfterSeconds = if (stale in staleOptions) stale else MetricsFormat.DEFAULT_STALE_SECONDS,
        )
    }

    fun save(context: Context, settings: AppSettings) {
        context.getSharedPreferences(MetricsFormat.SETTINGS_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(MetricsFormat.PREF_REFRESH_SECONDS,
                if (settings.refreshSeconds in refreshOptions) settings.refreshSeconds else MetricsFormat.DEFAULT_REFRESH_SECONDS)
            .putInt(MetricsFormat.PREF_STALE_SECONDS,
                if (settings.staleAfterSeconds in staleOptions) settings.staleAfterSeconds else MetricsFormat.DEFAULT_STALE_SECONDS)
            .apply()
    }
}
