package ir.se1.monitor.companion.sync

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import ir.se1.monitor.shared.MetricsFormat

/** Receives watch-initiated sync requests and schedules an immediate refresh of all servers. */
class PhoneWearListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        if (messageEvent.path == MetricsFormat.REQUEST_SYNC_PATH) {
            SyncScheduler.enqueueImmediate(applicationContext)
        }
    }
}
