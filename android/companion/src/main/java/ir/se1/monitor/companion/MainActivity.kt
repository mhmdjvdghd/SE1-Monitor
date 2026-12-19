package ir.se1.monitor.companion

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.wearable.Wearable
import ir.se1.monitor.companion.databinding.ActivityMainBinding
import ir.se1.monitor.companion.data.AppSettings
import ir.se1.monitor.companion.data.SecureTokenStore
import ir.se1.monitor.companion.data.SettingsStore
import ir.se1.monitor.companion.sync.MetricsSummary
import ir.se1.monitor.companion.sync.SyncManager
import ir.se1.monitor.companion.sync.SyncOutcome
import ir.se1.monitor.companion.sync.SyncScheduler
import ir.se1.monitor.companion.widget.Se1WidgetProvider
import ir.se1.monitor.shared.MetricsFormat
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var tokenStore: SecureTokenStore
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val syncing = AtomicBoolean(false)
    private val testing = AtomicBoolean(false)
    private var pollScheduled = false

    private val pollRunnable = object : Runnable {
        override fun run() {
            pollScheduled = false
            if (isFinishing || isDestroyed) return
            if (!hasUsableToken()) {
                updateStateUi()
                scheduleNextPoll()
                return
            }
            runSyncNow(manual = false)
            scheduleNextPoll()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tokenStore = SecureTokenStore(this)

        setupSpinners()
        loadFormFromSettings()
        setupListeners()
        updateTokenHint()
        updateStateUi()
        SyncScheduler.schedulePeriodic(this)
    }

    override fun onResume() {
        super.onResume()
        refreshWatchStatus()
        updateTokenHint()
        updateStateUi()
        SyncScheduler.schedulePeriodic(this)
        // Restart the visible-only foreground loop (default 10 seconds).
        handler.removeCallbacks(pollRunnable)
        pollScheduled = false
        pollRunnable.run()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(pollRunnable)
        pollScheduled = false
    }

    override fun onDestroy() {
        handler.removeCallbacks(pollRunnable)
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun setupSpinners() {
        val refreshLabels = SettingsStore.refreshOptions.map { "$it seconds" }
        binding.refreshSpinner.adapter = ArrayAdapter(this, R.layout.spinner_item, refreshLabels).apply {
            setDropDownViewResource(R.layout.spinner_dropdown_item)
        }
        val staleLabels = SettingsStore.staleOptions.map { "$it seconds" }
        binding.staleSpinner.adapter = ArrayAdapter(this, R.layout.spinner_item, staleLabels).apply {
            setDropDownViewResource(R.layout.spinner_dropdown_item)
        }
        binding.refreshSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                // Reschedule the foreground timer only if the interval changed while resumed.
                if (pollScheduled) {
                    handler.removeCallbacks(pollRunnable)
                    pollScheduled = false
                    scheduleNextPoll()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun loadFormFromSettings() {
        val settings = SettingsStore.load(this)
        binding.serverNameInput.setText(settings.serverName)
        binding.apiUrlInput.setText(settings.apiUrl)
        binding.refreshSpinner.setSelection(SettingsStore.refreshOptions.indexOf(settings.refreshSeconds).coerceAtLeast(0))
        binding.staleSpinner.setSelection(SettingsStore.staleOptions.indexOf(settings.staleAfterSeconds).coerceAtLeast(0))
        binding.tokenInput.setText("")
    }

    private fun setupListeners() {
        binding.saveButton.setOnClickListener { saveForm(showMessage = true) }
        binding.syncButton.setOnClickListener {
            if (saveForm(showMessage = false) != null) {
                runSyncNow(manual = true)
            }
        }
        binding.testButton.setOnClickListener { testConnection() }
    }

    private fun readFormSettings(): AppSettings? {
        val serverName = binding.serverNameInput.text?.toString()?.trim().orEmpty()
            .ifBlank { MetricsFormat.DEFAULT_SERVER_NAME }
        val apiUrl = binding.apiUrlInput.text?.toString()?.trim().orEmpty()
        val endpointError = MetricsFormat.validateEndpoint(apiUrl)
        if (endpointError != null) {
            showMessage(endpointError, isError = true)
            return null
        }
        val refresh = SettingsStore.refreshOptions.getOrElse(binding.refreshSpinner.selectedItemPosition) {
            MetricsFormat.DEFAULT_REFRESH_SECONDS
        }
        val stale = SettingsStore.staleOptions.getOrElse(binding.staleSpinner.selectedItemPosition) {
            MetricsFormat.DEFAULT_STALE_SECONDS
        }
        return AppSettings(serverName, apiUrl, refresh, stale)
    }

    private fun saveForm(showMessage: Boolean): AppSettings? {
        val settings = readFormSettings() ?: return null
        val typedToken = binding.tokenInput.text?.toString()?.trim().orEmpty()
        if (typedToken.isNotEmpty()) {
            tokenStore.saveToken(typedToken)
            binding.tokenInput.setText("")
        }
        if (!tokenStore.hasToken()) {
            showMessage("API token is required", isError = true)
            return null
        }
        SettingsStore.save(this, settings)
        Se1WidgetProvider.updateAll(this)
        updateTokenHint()
        SyncScheduler.schedulePeriodic(this)
        if (showMessage) showMessage("Settings saved", isError = false)
        return settings
    }

    private fun hasUsableToken(): Boolean = tokenStore.hasToken()

    private fun testConnection() {
        if (!testing.compareAndSet(false, true)) return
        val settings = readFormSettings()
        if (settings == null) {
            testing.set(false)
            return
        }
        val typedToken = binding.tokenInput.text?.toString()?.trim().orEmpty()
        val token = typedToken.ifBlank { tokenStore.getToken() }
        if (token.isNullOrBlank()) {
            testing.set(false)
            showMessage("API token is required", isError = true)
            return
        }
        showMessage("Testing connection\u2026", isError = false)
        executor.execute {
            val outcome = SyncManager.testConnection(
                apiUrl = settings.apiUrl,
                token = token,
                serverName = settings.serverName,
                staleAfterSeconds = settings.staleAfterSeconds,
            )
            handler.post {
                testing.set(false)
                showMessage(outcome.message, isError = !outcome.success)
            }
        }
    }

    private fun runSyncNow(manual: Boolean) {
        if (!syncing.compareAndSet(false, true)) return
        executor.execute {
            val outcome = SyncManager.syncNow(applicationContext)
            handler.post {
                syncing.set(false)
                updateStateUi()
                refreshWatchStatus()
                showMessage(outcome.message, isError = !outcome.success)
                if (manual) {
                    handler.removeCallbacks(pollRunnable)
                    pollScheduled = false
                    scheduleNextPoll()
                }
            }
        }
    }

    private fun scheduleNextPoll() {
        if (pollScheduled || isFinishing || isDestroyed) return
        val intervalMs = SettingsStore.load(this).refreshSeconds.coerceAtLeast(10) * 1_000L
        handler.postDelayed(pollRunnable, intervalMs)
        pollScheduled = true
    }

    private fun updateTokenHint() {
        binding.tokenHintText.text = if (tokenStore.hasToken()) {
            "Token stored securely (AES-256-GCM via Android Keystore). Leave blank to keep it."
        } else {
            "No token saved yet. It will be encrypted with Android Keystore."
        }
    }

    private fun refreshWatchStatus() {
        Wearable.getNodeClient(this).connectedNodes
            .addOnSuccessListener { nodes ->
                if (isFinishing || isDestroyed) return@addOnSuccessListener
                binding.watchStatusText.text = if (nodes.isEmpty()) {
                    "Watch: not connected"
                } else {
                    val names = nodes.joinToString(", ") { node ->
                        node.displayName.ifBlank { "Wear OS" }
                    }
                    "Watch: connected ($names)"
                }
            }
            .addOnFailureListener {
                if (!isFinishing && !isDestroyed) {
                    binding.watchStatusText.text = "Watch: status unavailable"
                }
            }
    }

    private fun updateStateUi() {
        val state = SyncManager.loadState(this)
        val (label, colorRes) = when (state.lastResult) {
            "online" -> "Server: ONLINE" to R.color.se1_green
            "offline" -> "Server: OFFLINE" to R.color.se1_red
            "error" -> "Connection error" to R.color.se1_red
            else -> "Not synced yet" to R.color.se1_muted
        }
        binding.connectionStatusText.text = label
        binding.connectionStatusText.setTextColor(getColor(colorRes))
        binding.lastSyncText.text =
            "Last successful sync: ${MetricsFormat.formatTimestamp(state.lastSyncMs)}"
        val summary = MetricsSummary.fromPayload(state.lastSuccessPayload)
        binding.metricsSummaryText.text = if (summary == null) {
            "No metrics yet. Configure the API endpoint and token, then sync or test the connection."
        } else {
            formatSummary(summary)
        }
        if (state.lastResult == "offline" || state.lastResult == "error") {
            binding.lastErrorText.visibility = if (state.lastError.isBlank()) View.GONE else View.VISIBLE
            binding.lastErrorText.text = "Last error: ${state.lastError}"
        } else {
            binding.lastErrorText.visibility = View.GONE
        }
    }

    private fun formatSummary(s: MetricsSummary): String = buildString {
        appendLine("CPU     ${MetricsFormat.formatPercent(s.cpuPercent)}    LOAD 1m ${String.format(Locale.US, "%.2f", s.load1)}")
        appendLine("RAM     ${MetricsFormat.formatPercent(s.ramPercent)}    ${s.memUsedMb} / ${s.memTotalMb} MB used")
        appendLine("DISK    ${MetricsFormat.formatPercent(s.diskPercent)}    ${String.format(Locale.US, "%.1f", s.diskUsedGb)} / ${String.format(Locale.US, "%.1f", s.diskTotalGb)} GB used")
        appendLine("AVAIL   ${String.format(Locale.US, "%.1f", s.diskAvailableGb)} GB free on /")
        appendLine("NET     \u2191${MetricsFormat.formatSpeed(s.uploadBytesPerSec)}/s  \u2193${MetricsFormat.formatSpeed(s.downloadBytesPerSec)}/s")
        appendLine("UPTIME  ${MetricsFormat.formatUptime(s.uptimeSeconds)}")
        append("SERVER TIME  ${s.timestamp}")
    }

    private fun showMessage(text: String, isError: Boolean) {
        binding.messageText.text = text
        binding.messageText.setTextColor(
            getColor(if (isError) R.color.se1_red else R.color.se1_cyan)
        )
    }
}
