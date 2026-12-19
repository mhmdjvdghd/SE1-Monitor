package ir.se1.monitor.companion.widget

import android.content.Context

/** Maps each AppWidget instance to the server it displays. */
object WidgetConfigStore {
    private const val PREFS = "se1_widget_config"
    private const val PREFIX = "widget_server_"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun serverIdFor(context: Context, widgetId: Int): String? =
        prefs(context).getString("$PREFIX$widgetId", null)?.takeIf { it.isNotBlank() }

    fun setServerId(context: Context, widgetId: Int, serverId: String) {
        prefs(context).edit().putString("$PREFIX$widgetId", serverId).apply()
    }

    fun removeWidget(context: Context, widgetId: Int) {
        prefs(context).edit().remove("$PREFIX$widgetId").apply()
    }
}
