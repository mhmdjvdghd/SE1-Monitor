package ir.se1.monitor.wear

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import ir.se1.monitor.shared.MetricsFormat
import ir.se1.monitor.wear.databinding.ActivityMainBinding
import ir.se1.monitor.wear.metrics.MetricsSnapshot
import ir.se1.monitor.wear.metrics.WatchMetricsStore
import ir.se1.monitor.wear.sync.WatchSyncRequester
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var binding: ActivityMainBinding
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 2_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.syncButton.setOnClickListener {
            WatchSyncRequester.requestNow(this)
            binding.infoText.text = "Sync requested from phone. Keep the phone nearby and the companion app installed."
            handler.postDelayed({ render() }, 1_500L)
        }
    }

    override fun onResume() {
        super.onResume()
        render()
        handler.postDelayed(refreshRunnable, 2_000L)
        WatchSyncRequester.maybeRequestSync(this, WatchMetricsStore.load(this))
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refreshRunnable)
    }

    private fun render() {
        val snapshot = WatchMetricsStore.load(this)
        val state = snapshot.state()
        binding.serverNameText.text = "${snapshot.serverName.ifBlank { MetricsFormat.DEFAULT_SERVER_NAME }} \u2022 Ubuntu VPS"
        binding.statusText.text = state.wireText
        binding.statusText.setTextColor(
            when (state) {
                MetricsSnapshot.ServerState.ONLINE -> getColor(R.color.se1_green)
                MetricsSnapshot.ServerState.STALE -> getColor(R.color.se1_amber)
                MetricsSnapshot.ServerState.OFFLINE -> getColor(R.color.se1_red)
                MetricsSnapshot.ServerState.NO_DATA -> getColor(R.color.se1_muted)
            }
        )
        binding.lastSyncText.text =
            "Last successful sync: ${MetricsFormat.formatTimestamp(snapshot.lastSyncMs)}"
        binding.metricsText.text = if (!snapshot.hasMetrics) {
            "Waiting for first sync.\nOpen SE1 Monitor on the phone while the watch is connected."
        } else {
            buildString {
                appendLine(
                    "CPU   ${MetricsFormat.formatPercent(snapshot.cpuPercent)}   LOAD ${String.format(Locale.US, "%.2f", snapshot.load1)}"
                )
                appendLine(
                    "RAM   ${MetricsFormat.formatPercent(snapshot.ramPercent)}   ${snapshot.memUsedMb}/${snapshot.memTotalMb} MB"
                )
                appendLine(
                    "DISK  ${MetricsFormat.formatPercent(snapshot.diskPercent)}   ${String.format(Locale.US, "%.1f", snapshot.diskUsedGb)}/${String.format(Locale.US, "%.1f", snapshot.diskTotalGb)} GB"
                )
                appendLine(
                    "FREE  ${String.format(Locale.US, "%.1f", snapshot.diskAvailableGb)} GB available"
                )
                appendLine(
                    "NET   \u2191${MetricsFormat.formatSpeed(snapshot.uploadBytesPerSec)}/s \u2193${MetricsFormat.formatSpeed(snapshot.downloadBytesPerSec)}/s"
                )
                append(
                    "UP    ${MetricsFormat.formatUptime(snapshot.uptimeSeconds)}"
                )
            }
        }
    }
}
