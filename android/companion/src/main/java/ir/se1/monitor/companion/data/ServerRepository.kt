package ir.se1.monitor.companion.data

import android.content.Context
import ir.se1.monitor.shared.MetricsFormat
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ServerConfig(
    val id: String,
    val name: String,
    val apiUrl: String,
)

/**
 * Stores any number of monitored servers plus the active server shown on the watch face and tile.
 * Migrates the single-server v0.1/v0.2/v0.3 settings, encrypted token and cached state.
 */
object ServerRepository {
    private const val KEY_SERVERS = "servers_json_v2"
    private const val KEY_ACTIVE = "active_server_id"
    private const val KEY_MIGRATED = "servers_migrated_v2"
    const val DEFAULT_SERVER_ID = "default"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(MetricsFormat.SETTINGS_PREFS, Context.MODE_PRIVATE)

    private fun parseServers(raw: String?): List<ServerConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<ServerConfig>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                if (id.isEmpty()) continue
                val name = obj.optString("name", "").trim().ifBlank { MetricsFormat.DEFAULT_SERVER_NAME }
                val url = obj.optString("api_url", "").trim().ifBlank { MetricsFormat.DEFAULT_API_URL }
                result.add(ServerConfig(id, name, url))
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serialize(servers: List<ServerConfig>): String {
        val array = JSONArray()
        for (server in servers) {
            array.put(
                JSONObject()
                    .put("id", server.id)
                    .put("name", server.name)
                    .put("api_url", server.apiUrl)
            )
        }
        return array.toString()
    }

    private fun ensureMigrated(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(KEY_MIGRATED, false)) return
        val existing = parseServers(p.getString(KEY_SERVERS, null))
        if (existing.isEmpty()) {
            val oldName = p.getString(MetricsFormat.PREF_SERVER_NAME, null)
                ?.trim()
                ?.ifBlank { MetricsFormat.DEFAULT_SERVER_NAME }
                ?: MetricsFormat.DEFAULT_SERVER_NAME
            val oldUrl = p.getString(MetricsFormat.PREF_API_URL, null)
                ?.trim()
                ?.ifBlank { MetricsFormat.DEFAULT_API_URL }
                ?: MetricsFormat.DEFAULT_API_URL
            val migrated = listOf(ServerConfig(DEFAULT_SERVER_ID, oldName, oldUrl))
            p.edit()
                .putString(KEY_SERVERS, serialize(migrated))
                .putString(KEY_ACTIVE, DEFAULT_SERVER_ID)
                .putBoolean(KEY_MIGRATED, true)
                .apply()
            SecureTokenStore(context).migrateLegacyToken(DEFAULT_SERVER_ID)
        } else {
            p.edit().putBoolean(KEY_MIGRATED, true).apply()
        }
    }

    fun loadServers(context: Context): List<ServerConfig> {
        ensureMigrated(context)
        return parseServers(prefs(context).getString(KEY_SERVERS, null))
    }

    fun saveServers(context: Context, servers: List<ServerConfig>) {
        prefs(context).edit()
            .putString(KEY_SERVERS, serialize(servers))
            .putBoolean(KEY_MIGRATED, true)
            .apply()
    }

    fun activeServerId(context: Context): String? {
        val servers = loadServers(context)
        if (servers.isEmpty()) return null
        val p = prefs(context)
        val active = p.getString(KEY_ACTIVE, null)
        if (active != null && servers.any { it.id == active }) return active
        val fallback = servers.first().id
        p.edit().putString(KEY_ACTIVE, fallback).apply()
        return fallback
    }

    fun activeServer(context: Context): ServerConfig? {
        val id = activeServerId(context) ?: return null
        return loadServers(context).firstOrNull { it.id == id }
    }

    fun setActiveServer(context: Context, serverId: String) {
        if (loadServers(context).any { it.id == serverId }) {
            prefs(context).edit().putString(KEY_ACTIVE, serverId).apply()
        }
    }

    fun getServer(context: Context, serverId: String): ServerConfig? =
        loadServers(context).firstOrNull { it.id == serverId }

    fun addServer(context: Context, name: String, apiUrl: String): ServerConfig {
        val servers = loadServers(context).toMutableList()
        val server = ServerConfig(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "Server ${servers.size + 1}" },
            apiUrl = MetricsFormat.normalizeEndpoint(apiUrl),
        )
        servers.add(server)
        saveServers(context, servers)
        if (prefs(context).getString(KEY_ACTIVE, null).isNullOrBlank()) {
            prefs(context).edit().putString(KEY_ACTIVE, server.id).apply()
        }
        return server
    }

    fun updateServer(context: Context, server: ServerConfig): ServerConfig {
        val normalized = server.copy(
            name = server.name.trim().ifBlank { MetricsFormat.DEFAULT_SERVER_NAME },
            apiUrl = MetricsFormat.normalizeEndpoint(server.apiUrl),
        )
        val servers = loadServers(context).map { if (it.id == normalized.id) normalized else it }
        saveServers(context, servers)
        return normalized
    }

    fun deleteServer(context: Context, serverId: String) {
        val remaining = loadServers(context).filterNot { it.id == serverId }
        saveServers(context, remaining)
        SecureTokenStore(context).deleteToken(serverId)
        val active = prefs(context).getString(KEY_ACTIVE, null)
        if (active == serverId) {
            val next = remaining.firstOrNull()?.id
            prefs(context).edit().apply {
                if (next == null) remove(KEY_ACTIVE) else putString(KEY_ACTIVE, next)
            }.apply()
        }
    }

    fun legacyStateServerId(): String = DEFAULT_SERVER_ID
}
