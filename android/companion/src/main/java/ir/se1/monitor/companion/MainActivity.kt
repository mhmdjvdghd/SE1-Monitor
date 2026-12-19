package ir.se1.monitor.companion

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.wearable.Wearable
import ir.se1.monitor.companion.data.AppSettings
import ir.se1.monitor.companion.data.SecureTokenStore
import ir.se1.monitor.companion.data.ServerConfig
import ir.se1.monitor.companion.data.ServerRepository
import ir.se1.monitor.companion.data.SettingsStore
import ir.se1.monitor.companion.databinding.ActivityMainBinding
import ir.se1.monitor.companion.sync.MetricsSummary
import ir.se1.monitor.companion.sync.SyncManager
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
    private var servers: List<ServerConfig> = emptyList()
    private var editingServerId: String? = null
    private var suppressServerSpinner = false

    private val pollRunnable = object : Runnable {
        override fun run() {
            pollScheduled = false
            if (isFinishing || isDestroyed) return
            if (ServerRepository.loadServers(this@MainActivity).isEmpty()) {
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

        setupGlobalSpinners()
        setupServerSpinner()
        setupListeners()
        loadGlobalSettings()

        val requested = intent?.getStringExtra(Se1WidgetProvider.EXTRA_OPEN_SERVER_ID)
        reloadServerList(selectId = requested ?: ServerRepository.activeServerId(this))
        updateTokenHint()
        updateActiveUi()
        updateStateUi()
        SyncScheduler.schedulePeriodic(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val requested = intent.getStringExtra(Se1WidgetProvider.EXTRA_OPEN_SERVER_ID)
        if (requested != null && servers.any { it.id == requested }) {
            selectServerForEdit(requested)
            selectSpinnerServer(requested)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshWatchStatus()
        updateTokenHint()
        updateActiveUi()
        updateStateUi()
        SyncScheduler.schedulePeriodic(this)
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

    private fun setupGlobalSpinners() {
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
                if (pollScheduled) {
                    handler.removeCallbacks(pollRunnable)
                    pollScheduled = false
                    scheduleNextPoll()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun setupServerSpinner() {
        binding.serverSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressServerSpinner) return
                val server = servers.getOrNull(position) ?: return
                if (server.id != editingServerId) {
                    selectServerForEdit(server.id)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun setupListeners() {
        binding.saveButton.setOnClickListener { saveForm(showMessage = true) }
        binding.syncButton.setOnClickListener {
            if (saveForm(showMessage = false) != null) {
                runSyncNow(manual = true)
            }
        }
        binding.testButton.setOnClickListener { testConnection() }
        binding.newServerButton.setOnClickListener { startNewServerForm() }
        binding.deleteServerButton.setOnClickListener { deleteSelectedServer() }
        binding.setActiveButton.setOnClickListener { setSelectedServerActive() }
    }

    private fun loadGlobalSettings() {
        val settings = SettingsStore.load(this)
        binding.refreshSpinner.setSelection(
            SettingsStore.refreshOptions.indexOf(settings.refreshSeconds).coerceAtLeast(0)
        )
        binding.staleSpinner.setSelection(
            SettingsStore.staleOptions.indexOf(settings.staleAfterSeconds).coerceAtLeast(0)
        )
    }

    private fun readGlobalSettings(): AppSettings {
        val refresh = SettingsStore.refreshOptions.getOrElse(binding.refreshSpinner.selectedItemPosition) {
            MetricsFormat.DEFAULT_REFRESH_SECONDS
        }
        val stale = SettingsStore.staleOptions.getOrElse(binding.staleSpinner.selectedItemPosition) {
            MetricsFormat.DEFAULT_STALE_SECONDS
        }
        return AppSettings(refresh, stale)
    }

    private fun reloadServerList(selectId: String?) {
        servers = ServerRepository.loadServers(this)
        val labels = if (servers.isEmpty()) listOf("No servers yet") else servers.map { it.name }
        suppressServerSpinner = true
        binding.serverSpinner.adapter = ArrayAdapter(this, R.layout.spinner_item, labels).apply {
            setDropDownViewResource(R.layout.spinner_dropdown_item)
        }
        val targetId = selectId ?: editingServerId ?: ServerRepository.activeServerId(this)
        val index = servers.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
        binding.serverSpinner.setSelection(index, false)
        suppressServerSpinner = false
        val server = servers.getOrNull(index)
        if (server != null) {
            selectServerForEdit(server.id)
        } else {
            editingServerId = null
            binding.serverNameInput.setText("")
            binding.apiUrlInput.setText("")
            binding.tokenInput.setText("")
            updateTokenHint()
            updateActiveUi()
            updateStateUi()
        }
    }

    private fun selectSpinnerServer(serverId: String) {
        val index = servers.indexOfFirst { it.id == serverId }
        if (index < 0) return
        suppressServerSpinner = true
        binding.serverSpinner.setSelection(index, false)
        suppressServerSpinner = false
    }

    private fun selectServerForEdit(serverId: String) {
        val server = servers.firstOrNull { it.id == serverId }
        if (server == null) {
            startNewServerForm()
            return
        }
        editingServerId = server.id
        binding.serverNameInput.setText(server.name)
        binding.apiUrlInput.setText(server.apiUrl)
        binding.tokenInput.setText("")
        updateTokenHint()
        updateActiveUi()
        updateStateUi()
    }

    private fun startNewServerForm() {
        editingServerId = null
        binding.serverNameInput.setText("")
        binding.apiUrlInput.setText("")
        binding.tokenInput.setText("")
        updateTokenHint()
        updateActiveUi()
        updateStateUi()
        showMessage("Enter the new server details, then tap SAVE", isError = false)
    }

    private data class ServerForm(val name: String, val apiUrl: String, val token: String)

    private fun readServerForm(): ServerForm? {
        val name = binding.serverNameInput.text?.toString()?.trim().orEmpty()
            .ifBlank {
                if (editingServerId == null) "Server ${servers.size + 1}" else MetricsFormat.DEFAULT_SERVER_NAME
            }
        val apiUrl = binding.apiUrlInput.text?.toString()?.trim().orEmpty()
        MetricsFormat.validateEndpoint(apiUrl)?.let { error ->
            showMessage(error, isError = true)
            return null
        }
        val typedToken = binding.tokenInput.text?.toString()?.trim().orEmpty()
        val hasExisting = editingServerId?.let { tokenStore.hasToken(it) } ?: false
        if (typedToken.isEmpty() && !hasExisting) {
            showMessage("API token is required for this server", isError = true)
            return null
        }
        return ServerForm(name, apiUrl, typedToken)
    }

    private fun saveForm(showMessage: Boolean): ServerConfig? {
        val form = readServerForm() ?: return null
        SettingsStore.save(this, readGlobalSettings())

        val saved = if (editingServerId == null) {
            val created = ServerRepository.addServer(this, form.name, form.apiUrl)
            tokenStore.saveToken(created.id, form.token)
            ServerRepository.setActiveServer(this, created.id)
            created
        } else {
            val existing = ServerRepository.getServer(this, editingServerId!!) ?: return null
            val updated = ServerRepository.updateServer(this, existing.copy(name = form.name, apiUrl = form.apiUrl))
            if (form.token.isNotEmpty()) tokenStore.saveToken(updated.id, form.token)
            updated
        }

        editingServerId = saved.id
        reloadServerList(saved.id)
        Se1WidgetProvider.updateAll(this)
        refreshWatchStatus()
        SyncScheduler.schedulePeriodic(this)
        val active = ServerRepository.activeServer(this)
        if (active?.id == saved.id) {
            SyncScheduler.enqueueImmediate(this, saved.id)
        }
        if (showMessage) showMessage("Saved ${saved.name}", isError = false)
        return saved
    }

    private fun deleteSelectedServer() {
        val id = editingServerId
        if (id == null) {
            showMessage("Select a saved server to delete", isError = true)
            return
        }
        if (servers.size <= 1) {
            showMessage("At least one server is required", isError = true)
            return
        }
        val name = servers.firstOrNull { it.id == id }?.name ?: "Server"
        ServerRepository.deleteServer(this, id)
        val activeId = ServerRepository.activeServerId(this)
        editingServerId = null
        reloadServerList(activeId)
        Se1WidgetProvider.updateAll(this)
        executor.execute { SyncManager.pushActiveToWatch(applicationContext) }
        SyncScheduler.enqueueImmediate(this)
        showMessage("Deleted $name", isError = false)
    }

    private fun setSelectedServerActive() {
        val id = editingServerId
        if (id == null) {
            showMessage("Save the server first", isError = true)
            return
        }
        val server = servers.firstOrNull { it.id == id } ?: return
        ServerRepository.setActiveServer(this, id)
        updateActiveUi()
        updateStateUi()
        showMessage("${server.name} is now active on the watch face and tile", isError = false)
        executor.execute {
            SyncManager.pushActiveToWatch(applicationContext)
            SyncScheduler.enqueueImmediate(applicationContext, id)
        }
    }

    private fun testConnection() {
        if (!testing.compareAndSet(false, true)) return
        val name = binding.serverNameInput.text?.toString()?.trim().orEmpty()
            .ifBlank { MetricsFormat.DEFAULT_SERVER_NAME }
        val apiUrl = binding.apiUrlInput.text?.toString()?.trim().orEmpty()
        MetricsFormat.validateEndpoint(apiUrl)?.let {
            testing.set(false)
            showMessage(it, isError = true)
            return
        }
        val typedToken = binding.tokenInput.text?.toString()?.trim().orEmpty()
        val token = typedToken.ifBlank { editingServerId?.let { tokenStore.getToken(it) }.orEmpty() }
        if (token.isBlank()) {
            testing.set(false)
            showMessage("API token is required for this server", isError = true)
            return
        }
        val stale = readGlobalSettings().staleAfterSeconds
        showMessage("Testing connection\u2026", isError = false)
        executor.execute {
            val outcome = SyncManager.testConnection(
                apiUrl = apiUrl,
                token = token,
                serverName = name,
                staleAfterSeconds = stale,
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
            val outcome = SyncManager.syncAll(applicationContext)
            handler.post {
                syncing.set(false)
                updateStateUi()
                updateActiveUi()
                refreshWatchStatus()
                showMessage(outcome.message, isError = !outcome.allSuccess)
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
        val id = editingServerId
        binding.tokenHintText.text = when {
            id == null -> "New server: enter its API token. It will be encrypted with Android Keystore."
            tokenStore.hasToken(id) ->
                "Token stored securely for this server (AES-256-GCM via Android Keystore). Leave blank to keep it."
            else -> "No token saved for this server yet. It will be encrypted with Android Keystore."
        }
    }

    private fun updateActiveUi() {
        val active = ServerRepository.activeServer(this)
        binding.activeServerText.text = "Active on watch face & tile: ${active?.name ?: "none"}"
        val selectedIsActive = editingServerId != null && active?.id == editingServerId
        binding.setActiveButton.isEnabled = editingServerId != null && !selectedIsActive
        binding.setActiveButton.text = if (selectedIsActive) {
            "ACTIVE ON WATCH FACE & TILE"
        } else {
            "USE ON WATCH FACE & TILE"
        }
        binding.deleteServerButton.isEnabled = editingServerId != null && servers.size > 1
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
        val selectedId = editingServerId
        if (selectedId == null) {
            binding.connectionStatusText.text = if (servers.isEmpty()) "No servers configured" else "New server"
            binding.connectionStatusText.setTextColor(getColor(R.color.se1_muted))
            binding.lastSyncText.text = "Last successful sync: \u2014"
            binding.metricsSummaryText.text = if (servers.isEmpty()) {
                "Tap NEW SERVER to add your first server. You can add multiple servers and place one home-screen widget for each."
            } else {
                "Fill in the server details above and tap SAVE, then TEST or SYNC NOW."
            }
            binding.lastErrorText.visibility = View.GONE
            return
        }
        val state = SyncManager.loadState(this, selectedId)
        val serverName = servers.firstOrNull { it.id == selectedId }?.name ?: "Server"
        val (label, colorRes) = when (state.lastResult) {
            "online" -> "$serverName: ONLINE" to R.color.se1_green
            "offline" -> "$serverName: OFFLINE" to R.color.se1_red
            "error" -> "$serverName: Connection error" to R.color.se1_red
            else -> "$serverName: Not synced yet" to R.color.se1_muted
        }
        binding.connectionStatusText.text = label
        binding.connectionStatusText.setTextColor(getColor(colorRes))
        binding.lastSyncText.text =
            "Last successful sync: ${MetricsFormat.formatTimestamp(state.lastSyncMs)}"
        val summary = MetricsSummary.fromPayload(state.lastSuccessPayload)
        binding.metricsSummaryText.text = if (summary == null) {
            "No metrics yet for $serverName. Tap TEST or SYNC NOW after saving the endpoint and token."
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
        appendLine("SERVER  ${s.server}")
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
