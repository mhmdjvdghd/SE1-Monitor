package ir.se1.monitor.wear

import android.content.ComponentName
import android.util.Log
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService
import ir.se1.monitor.shared.MetricsFormat
import ir.se1.monitor.wear.complications.CpuComplicationService
import ir.se1.monitor.wear.complications.DiskComplicationService
import ir.se1.monitor.wear.complications.NetComplicationService
import ir.se1.monitor.wear.complications.RamComplicationService
import ir.se1.monitor.wear.complications.StatusComplicationService
import ir.se1.monitor.wear.complications.SyncComplicationService
import ir.se1.monitor.wear.complications.UptimeComplicationService
import ir.se1.monitor.wear.metrics.WatchMetricsStore
import ir.se1.monitor.wear.tile.Se1TileService

/** Receives fresh metrics from the phone companion over Wearable Data Layer. */
class WearDataListenerService : WearableListenerService() {

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        super.onDataChanged(dataEvents)
        var changed = false
        for (event in dataEvents) {
            val dataItem = event.dataItem
            if (dataItem.uri.path != MetricsFormat.DATA_PATH) continue
            val payload = try {
                DataMapItem.fromDataItem(dataItem)
                    .dataMap
                    .getString(MetricsFormat.KEY_PAYLOAD)
            } catch (error: Exception) {
                Log.w(TAG, "Malformed data item: ${error.message}")
                null
            }
            if (!payload.isNullOrBlank() && WatchMetricsStore.savePayload(this, payload)) {
                changed = true
            }
        }
        if (changed) {
            notifyComplicationProviders()
            notifyTile()
            Log.i(TAG, "Updated cached metrics and requested complication/tile refresh")
        }
    }

    private fun notifyTile() {
        try {
            TileService.getUpdater(this).requestUpdate(Se1TileService::class.java)
        } catch (error: Exception) {
            Log.w(TAG, "Tile update request failed: ${error.message}")
        }
    }

    private fun notifyComplicationProviders() {
        val providers = listOf(
            StatusComplicationService::class.java,
            CpuComplicationService::class.java,
            RamComplicationService::class.java,
            DiskComplicationService::class.java,
            NetComplicationService::class.java,
            UptimeComplicationService::class.java,
            SyncComplicationService::class.java,
        )
        for (provider in providers) {
            try {
                ComplicationDataSourceUpdateRequester.create(
                    context = this,
                    complicationDataSourceComponent = ComponentName(this, provider),
                ).requestUpdateAll()
            } catch (error: Exception) {
                Log.w(TAG, "Complication update request failed for ${provider.simpleName}: ${error.message}")
            }
        }
    }

    companion object {
        private const val TAG = "Se1WearDataListener"
    }
}
