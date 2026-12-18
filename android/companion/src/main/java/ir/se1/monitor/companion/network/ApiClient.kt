package ir.se1.monitor.companion.network

import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

data class ApiResult(
    val success: Boolean,
    val httpCode: Int?,
    val body: String?,
    val error: String?,
    val latencyMs: Long,
)

/** Minimal HTTPS client for the monitoring API (stdlib HttpURLConnection). */
object ApiClient {
    private const val MAX_BODY_CHARS = 32_768

    fun fetchMetrics(url: String, token: String, timeoutMs: Int = 12_000): ApiResult {
        val startedAt = System.nanoTime()
        fun latency(): Long = (System.nanoTime() - startedAt) / 1_000_000L
        if (token.isBlank()) {
            return ApiResult(false, null, null, "API token is empty", 0)
        }
        val parsed = try {
            URL(url)
        } catch (_: Exception) {
            return ApiResult(false, null, null, "Invalid API endpoint URL", 0)
        }
        if (!parsed.protocol.equals("https", ignoreCase = true)) {
            return ApiResult(false, null, null, "API endpoint must use https://", 0)
        }

        var connection: HttpURLConnection? = null
        return try {
            connection = (parsed.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "SE1Monitor-Android/0.1.0")
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }?.take(MAX_BODY_CHARS)
            if (code in 200..299) {
                if (body.isNullOrBlank()) {
                    ApiResult(false, code, null, "Empty response from server", latency())
                } else {
                    ApiResult(true, code, body, null, latency())
                }
            } else {
                val message = when (code) {
                    401, 403 -> "Unauthorized - check the API token"
                    404 -> "Endpoint not found (HTTP 404)"
                    405 -> "Endpoint rejected GET (HTTP 405)"
                    429 -> "Rate limited - retry shortly"
                    in 500..599 -> "Server error (HTTP $code)"
                    else -> "HTTP $code"
                }
                ApiResult(false, code, null, message, latency())
            }
        } catch (_: SocketTimeoutException) {
            ApiResult(false, null, null, "Connection timed out", latency())
        } catch (_: UnknownHostException) {
            ApiResult(false, null, null, "Server host not found (DNS/offline)", latency())
        } catch (error: SSLException) {
            ApiResult(false, null, null, "TLS error: ${error.message ?: "certificate problem"}", latency())
        } catch (_: IOException) {
            ApiResult(false, null, null, "Server offline or network error", latency())
        } catch (error: Exception) {
            ApiResult(false, null, null, "Request failed: ${error.message ?: "unknown error"}", latency())
        } finally {
            connection?.disconnect()
        }
    }
}
