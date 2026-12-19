package ir.se1.monitor.companion.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import ir.se1.monitor.companion.R
import ir.se1.monitor.companion.data.ServerRepository
import ir.se1.monitor.companion.databinding.ActivityWidgetConfigureBinding

/** Lets the user choose which configured server a new home-screen widget displays. */
class Se1WidgetConfigureActivity : AppCompatActivity() {
    private lateinit var binding: ActivityWidgetConfigureBinding
    private var widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        binding = ActivityWidgetConfigureBinding.inflate(layoutInflater)
        setContentView(binding.root)

        widgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val servers = ServerRepository.loadServers(this)
        val existingId = WidgetConfigStore.serverIdFor(this, widgetId)
            ?: ServerRepository.activeServerId(this)
        if (servers.isEmpty()) {
            binding.configureEmptyText.visibility = View.VISIBLE
            binding.configureServerSpinner.visibility = View.GONE
            binding.configureSaveButton.isEnabled = false
        } else {
            binding.configureEmptyText.visibility = View.GONE
            binding.configureServerSpinner.visibility = View.VISIBLE
            val labels = servers.map { "${it.name}  (${it.apiUrl})" }
            binding.configureServerSpinner.adapter =
                ArrayAdapter(this, R.layout.spinner_item, labels).apply {
                    setDropDownViewResource(R.layout.spinner_dropdown_item)
                }
            val preselect = servers.indexOfFirst { it.id == existingId }
            if (preselect >= 0) binding.configureServerSpinner.setSelection(preselect)
            binding.configureSaveButton.isEnabled = true
        }

        binding.configureSaveButton.setOnClickListener {
            if (servers.isEmpty()) {
                finish()
                return@setOnClickListener
            }
            val position = binding.configureServerSpinner.selectedItemPosition
            val server = servers.getOrNull(position) ?: servers.first()
            WidgetConfigStore.setServerId(this, widgetId, server.id)
            Se1WidgetProvider.updateWidget(this, widgetId, server.id)
            val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            setResult(Activity.RESULT_OK, result)
            finish()
        }
        binding.configureCancelButton.setOnClickListener { finish() }
    }
}
