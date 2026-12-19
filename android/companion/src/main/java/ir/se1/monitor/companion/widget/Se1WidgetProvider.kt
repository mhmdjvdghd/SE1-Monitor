package ir.se1.monitor.companion.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import ir.se1.monitor.companion.MainActivity
import ir.se1.monitor.companion.R
import ir.se1.monitor.companion.data.ServerConfig
import ir.se1.monitor.companion.data.ServerRepository
import ir.se1.monitor.companion.data.SettingsStore
import ir.se1.monitor.companion.sync.MetricsSummary
import ir.se1.monitor.companion.sync.SyncManager
import ir.se1.monitor.companion.sync.SyncScheduler
import ir.se1.monitor.shared.MetricsFormat
import kotlin.math.roundToInt

/**
 * Android home screen widget for Server Monitor.
 *
 * Each widget instance is configured for one server and keeps its own sync button.
 */
class Se1WidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, buildViews(context, id))
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (id in appWidgetIds) WidgetConfigStore.removeWidget(context, id)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        SyncScheduler.schedulePeriodic(context.applicationContext)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_SYNC) {
            val serverId = intent.getStringExtra(EXTRA_SERVER_ID)
            SyncScheduler.enqueueImmediate(context.applicationContext, serverId)
        }
    }

    companion object {
        const val ACTION_SYNC = "ir.se1.monitor.companion.widget.ACTION_SYNC"
        const val EXTRA_SERVER_ID = "server_id"
        const val EXTRA_OPEN_SERVER_ID = "open_server_id"

        fun updateAll(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val ids = manager.getAppWidgetIds(
                ComponentName(appContext, Se1WidgetProvider::class.java)
            )
            for (id in ids) {
                manager.updateAppWidget(id, buildViews(appContext, id))
            }
        }

        fun updateWidget(context: Context, widgetId: Int, serverId: String?) {
            if (serverId != null) WidgetConfigStore.setServerId(context, widgetId, serverId)
            val manager = AppWidgetManager.getInstance(context.applicationContext)
            manager.updateAppWidget(widgetId, buildViews(context.applicationContext, widgetId))
        }

        private fun buildViews(context: Context, widgetId: Int): RemoteViews {
            val servers = ServerRepository.loadServers(context)
            val configuredId = WidgetConfigStore.serverIdFor(context, widgetId)
                ?: ServerRepository.activeServerId(context)
            val server = servers.firstOrNull { it.id == configuredId }
            val views = RemoteViews(context.packageName, R.layout.widget_se1_monitor)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            val openIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (server != null) putExtra(EXTRA_OPEN_SERVER_ID, server.id)
            }
            views.setOnClickPendingIntent(
                R.id.widgetRoot,
                PendingIntent.getActivity(context, widgetId, openIntent, flags),
            )

            if (server == null) {
                views.setTextViewText(R.id.widgetTitle, "SERVER MONITOR")
                views.setTextViewText(R.id.widgetStatus, "\u25CF NO SERVER")
                views.setTextColor(R.id.widgetStatus, context.getColor(R.color.se1_amber))
                setMetric(views, R.id.widgetCpuBar, R.id.widgetCpuValue, null)
                setMetric(views, R.id.widgetRamBar, R.id.widgetRamValue, null)
                setMetric(views, R.id.widgetDiskBar, R.id.widgetDiskValue, null)
                views.setTextViewText(R.id.widgetNetText, "Open app to configure")
                views.setTextViewText(R.id.widgetUptimeText, "")
                views.setTextViewText(R.id.widgetSyncText, "SYNC \u2014")
                val openBroadcast = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                views.setOnClickPendingIntent(
                    R.id.widgetSyncButton,
                    PendingIntent.getActivity(context, 9000 + widgetId, openBroadcast, flags),
                )
                return views
            }

            renderServer(context, views, server, widgetId, flags)
            return views
        }

        private fun renderServer(
            context: Context,
            views: RemoteViews,
            server: ServerConfig,
            widgetId: Int,
            flags: Int,
        ) {
            val settings = SettingsStore.load(context)
            val state = SyncManager.loadState(context, server.id)
            val summary = MetricsSummary.fromPayload(state.lastSuccessPayload)
            val now = System.currentTimeMillis()
            val isOffline = state.lastResult == "offline" || state.lastResult == "error"

            val statusText = when {
                summary == null && state.lastResult == "never" -> "NO DATA"
                isOffline -> "OFFLINE"
                summary == null -> "NO DATA"
                state.lastResult == "never" -> "NO DATA"
                now - state.lastSyncMs > settings.staleAfterSeconds * 1000L -> "STALE"
                else -> "ONLINE"
            }
            val statusColor = context.getColor(
                when (statusText) {
                    "ONLINE" -> R.color.se1_green
                    "STALE" -> R.color.se1_amber
                    "OFFLINE" -> R.color.se1_red
                    else -> R.color.se1_muted
                }
            )

            views.setTextViewText(R.id.widgetTitle, server.name.uppercase())
            views.setTextViewText(R.id.widgetStatus, "\u25CF $statusText")
            views.setTextColor(R.id.widgetStatus, statusColor)

            if (summary != null) {
                setMetric(views, R.id.widgetCpuBar, R.id.widgetCpuValue, summary.cpuPercent)
                setMetric(views, R.id.widgetRamBar, R.id.widgetRamValue, summary.ramPercent)
                setMetric(views, R.id.widgetDiskBar, R.id.widgetDiskValue, summary.diskPercent)
                views.setTextViewText(
                    R.id.widgetNetText,
                    "NET \u2191${MetricsFormat.formatSpeed(summary.uploadBytesPerSec)}/s \u2193${MetricsFormat.formatSpeed(summary.downloadBytesPerSec)}/s",
                )
                views.setTextViewText(
                    R.id.widgetUptimeText,
                    "UP ${MetricsFormat.formatUptime(summary.uptimeSeconds)}",
                )
                views.setTextViewText(
                    R.id.widgetSyncText,
                    "SYNC ${MetricsFormat.formatSyncClock(state.lastSyncMs, now)}",
                )
            } else {
                setMetric(views, R.id.widgetCpuBar, R.id.widgetCpuValue, null)
                setMetric(views, R.id.widgetRamBar, R.id.widgetRamValue, null)
                setMetric(views, R.id.widgetDiskBar, R.id.widgetDiskValue, null)
                views.setTextViewText(R.id.widgetNetText, "NET \u2014")
                views.setTextViewText(R.id.widgetUptimeText, "UP \u2014")
                views.setTextViewText(R.id.widgetSyncText, "SYNC NEVER")
            }

            val syncIntent = Intent(context, Se1WidgetProvider::class.java).apply {
                action = ACTION_SYNC
                putExtra(EXTRA_SERVER_ID, server.id)
            }
            views.setOnClickPendingIntent(
                R.id.widgetSyncButton,
                PendingIntent.getBroadcast(context, 1000 + widgetId, syncIntent, flags),
            )
        }

        private fun setMetric(
            views: RemoteViews,
            barId: Int,
            valueId: Int,
            percent: Double?,
        ) {
            if (percent == null) {
                views.setProgressBar(barId, 100, 0, false)
                views.setTextViewText(valueId, "\u2014")
            } else {
                val clamped = percent.coerceIn(0.0, 100.0)
                views.setProgressBar(barId, 100, clamped.roundToInt(), false)
                views.setTextViewText(valueId, MetricsFormat.formatPercent(clamped))
            }
        }
    }
}
