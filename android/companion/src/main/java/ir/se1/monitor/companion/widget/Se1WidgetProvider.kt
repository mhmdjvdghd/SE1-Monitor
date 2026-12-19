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
import ir.se1.monitor.companion.data.SettingsStore
import ir.se1.monitor.companion.sync.MetricsSummary
import ir.se1.monitor.companion.sync.SyncManager
import ir.se1.monitor.companion.sync.SyncScheduler
import ir.se1.monitor.shared.MetricsFormat
import kotlin.math.roundToInt

/**
 * Android home screen widget for SE1 Monitor.
 *
 * Uses the same cached phone-side payload as the app and watch. Tapping the widget opens the
 * companion app; tapping SYNC enqueues an immediate network-constrained WorkManager sync.
 */
class Se1WidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        updateWidgets(context, appWidgetManager, appWidgetIds)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        SyncScheduler.schedulePeriodic(context.applicationContext)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_SYNC) {
            SyncScheduler.enqueueImmediate(context.applicationContext)
        }
    }

    companion object {
        const val ACTION_SYNC = "ir.se1.monitor.companion.widget.ACTION_SYNC"

        fun updateAll(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val ids = manager.getAppWidgetIds(
                ComponentName(appContext, Se1WidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) {
                updateWidgets(appContext, manager, ids)
            }
        }

        private fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
        ) {
            val views = buildViews(context)
            for (id in ids) {
                manager.updateAppWidget(id, views)
            }
        }

        private fun buildViews(context: Context): RemoteViews {
            val settings = SettingsStore.load(context)
            val state = SyncManager.loadState(context)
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

            val views = RemoteViews(context.packageName, R.layout.widget_se1_monitor)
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

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val openIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            views.setOnClickPendingIntent(
                R.id.widgetRoot,
                PendingIntent.getActivity(context, 0, openIntent, flags),
            )
            val syncIntent = Intent(context, Se1WidgetProvider::class.java).apply {
                action = ACTION_SYNC
            }
            views.setOnClickPendingIntent(
                R.id.widgetSyncButton,
                PendingIntent.getBroadcast(context, 1, syncIntent, flags),
            )
            return views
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
