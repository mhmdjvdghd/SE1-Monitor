package ir.se1.monitor.wear.complications

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import ir.se1.monitor.shared.MetricsFormat
import ir.se1.monitor.wear.MainActivity
import ir.se1.monitor.wear.metrics.MetricsSnapshot
import ir.se1.monitor.wear.metrics.WatchMetricsStore
import ir.se1.monitor.wear.sync.WatchSyncRequester

enum class ComplicationKind(val type: ComplicationType) {
    STATUS(ComplicationType.RANGED_VALUE),
    CPU(ComplicationType.RANGED_VALUE),
    RAM(ComplicationType.RANGED_VALUE),
    DISK(ComplicationType.RANGED_VALUE),
    NET(ComplicationType.SHORT_TEXT),
    UPTIME(ComplicationType.SHORT_TEXT),
    SYNC(ComplicationType.SHORT_TEXT),
}

/**
 * Shared implementation for the seven SE1 complication providers. Each subclass
 * only selects which metric it exposes to the Watch Face Format watch face.
 */
abstract class Se1ComplicationService : SuspendingComplicationDataSourceService() {
    abstract val kind: ComplicationKind

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val snapshot = WatchMetricsStore.load(this)
        WatchSyncRequester.maybeRequestSync(this, snapshot)
        if (request.complicationType != kind.type) return NoDataComplicationData()
        return render(snapshot, kind, includeTapAction = true)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        if (type != kind.type) return NoDataComplicationData()
        return render(MetricsSnapshot.preview(), kind, includeTapAction = false, preview = true)
    }

    private fun render(
        snapshot: MetricsSnapshot,
        kind: ComplicationKind,
        includeTapAction: Boolean,
        preview: Boolean = false,
    ): ComplicationData {
        val now = System.currentTimeMillis()
        val tapAction = if (includeTapAction) launchAppIntent() else null
        val server = snapshot.serverName.ifBlank { MetricsFormat.DEFAULT_SERVER_NAME }

        return when (kind) {
            ComplicationKind.STATUS -> {
                val state = snapshot.state(now)
                val text = PlainComplicationText.Builder(state.wireText).build()
                val description = PlainComplicationText.Builder("$server server status ${state.wireText}").build()
                RangedValueComplicationData.Builder(
                    value = snapshot.stateRangeValue(now),
                    min = 0f,
                    max = 1f,
                    contentDescription = description,
                )
                    .setText(text)
                    .setTapAction(tapAction)
                    .build()
            }

            ComplicationKind.CPU -> rangedPercent(
                snapshot = snapshot,
                percent = snapshot.cpuPercent,
                label = "CPU",
                description = "$server CPU usage",
                tapAction = tapAction,
            )

            ComplicationKind.RAM -> rangedPercent(
                snapshot = snapshot,
                percent = snapshot.ramPercent,
                label = "RAM",
                description = "$server RAM usage",
                tapAction = tapAction,
            )

            ComplicationKind.DISK -> rangedPercent(
                snapshot = snapshot,
                percent = snapshot.diskPercent,
                label = "DISK",
                description = "$server disk usage",
                tapAction = tapAction,
            )

            ComplicationKind.NET -> {
                val text = if (snapshot.hasMetrics) {
                    MetricsFormat.formatSpeedPair(snapshot.uploadBytesPerSec, snapshot.downloadBytesPerSec)
                } else {
                    "\u2014"
                }
                shortText(text, "$server network speed $text", tapAction)
            }

            ComplicationKind.UPTIME -> {
                val text = if (snapshot.hasMetrics) {
                    MetricsFormat.formatUptime(snapshot.uptimeSeconds)
                } else {
                    "\u2014"
                }
                shortText(text, "$server uptime $text", tapAction)
            }

            ComplicationKind.SYNC -> {
                val text = MetricsFormat.formatSyncClock(snapshot.lastSyncMs, now)
                shortText(text, "$server last sync $text", tapAction)
            }
        }.also {
            // preview flag currently only affects no fields; kept for future
            // display preferences without changing the provider contract.
            if (preview) Unit
        }
    }

    private fun rangedPercent(
        snapshot: MetricsSnapshot,
        percent: Double,
        label: String,
        description: String,
        tapAction: PendingIntent?,
    ): ComplicationData {
        val hasValue = snapshot.hasMetrics
        val safePercent = if (hasValue) percent.coerceIn(0.0, 100.0) else 0.0
        val textValue = if (hasValue) MetricsFormat.formatPercent(safePercent) else "\u2014"
        val text = PlainComplicationText.Builder(textValue).build()
        val contentDescription = PlainComplicationText.Builder("$description $textValue").build()
        return RangedValueComplicationData.Builder(
            value = safePercent.toFloat(),
            min = 0f,
            max = 100f,
            contentDescription = contentDescription,
        )
            .setText(text)
            .setTapAction(tapAction)
            .build()
    }

    private fun shortText(textValue: String, description: String, tapAction: PendingIntent?): ComplicationData {
        val text = PlainComplicationText.Builder(textValue).build()
        val contentDescription = PlainComplicationText.Builder(description).build()
        return ShortTextComplicationData.Builder(
            text = text,
            contentDescription = contentDescription,
        )
            .setTapAction(tapAction)
            .build()
    }

    private fun launchAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class StatusComplicationService : Se1ComplicationService() {
    override val kind = ComplicationKind.STATUS
}

class CpuComplicationService : Se1ComplicationService() {
    override val kind = ComplicationKind.CPU
}

class RamComplicationService : Se1ComplicationService() {
    override val kind = ComplicationKind.RAM
}

class DiskComplicationService : Se1ComplicationService() {
    override val kind = ComplicationKind.DISK
}

class NetComplicationService : Se1ComplicationService() {
    override val kind = ComplicationKind.NET
}

class UptimeComplicationService : Se1ComplicationService() {
    override val kind = ComplicationKind.UPTIME
}

class SyncComplicationService : Se1ComplicationService() {
    override val kind = ComplicationKind.SYNC
}
