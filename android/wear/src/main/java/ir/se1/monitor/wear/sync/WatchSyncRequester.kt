package ir.se1.monitor.wear.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.Wearable
import ir.se1.monitor.shared.MetricsFormat
import ir.se1.monitor.wear.metrics.MetricsSnapshot

/**
 * Asks the phone companion to refresh the server metrics.
 *
 * The watch has no network configuration or API token. It sends a tiny Data Layer
 * message to the phone app, which performs the authenticated HTTPS request and
 * pushes fresh metrics back as a DataItem. Requests are rate-limited locally to
 * avoid waking the phone on every complication redraw.
 */
object WatchSyncRequester {
    private const val TAG = "WatchSyncRequester"
    private const val REQUEST_DEBOUNCE_MS = 20_000L
    private const val MANUAL_DEBOUNCE_MS = 4_000L

    fun maybeRequestSync(context: Context, snapshot: MetricsSnapshot, nowMs: Long = System.currentTimeMillis()) {
        if (snapshot.payloadPresent && snapshot.statusOnline && nowMs - snapshot.fetchedAtMs < 20_000L) {
            return
        }
        sendRequest(context, nowMs, REQUEST_DEBOUNCE_MS)
    }

    fun requestNow(context: Context) {
        sendRequest(context, System.currentTimeMillis(), MANUAL_DEBOUNCE_MS)
    }

    private fun sendRequest(context: Context, nowMs: Long, debounceMs: Long) {
        val prefs = context.getSharedPreferences(MetricsFormat.WATCH_PREFS, Context.MODE_PRIVATE)
        val lastRequest = prefs.getLong(MetricsFormat.PREF_LAST_REQUEST_MS, 0L)
        if (nowMs - lastRequest < debounceMs) return
        prefs.edit().putLong(MetricsFormat.PREF_LAST_REQUEST_MS, nowMs).apply()

        val messageClient = Wearable.getMessageClient(context)
        Wearable.getNodeClient(context).connectedNodes
            .addOnSuccessListener { nodes ->
                for (node in nodes) {
                    messageClient.sendMessage(
                        node.id,
                        MetricsFormat.REQUEST_SYNC_PATH,
                        ByteArray(0),
                    ).addOnFailureListener { error ->
                        Log.w(TAG, "Could not ask phone ${node.displayName} to sync: ${error.message}")
                    }
                }
            }
            .addOnFailureListener { error ->
                Log.w(TAG, "Unable to list connected nodes: ${error.message}")
            }
    }
}
