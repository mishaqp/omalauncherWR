package dev.omalauncher.eta

import dev.omalauncher.system.readUpTo
import java.io.IOException
import java.net.HttpURLConnection
import org.json.JSONException
import org.json.JSONObject

private const val MAX_ERROR_BYTES = 8192
private const val MAX_RETRY_SECONDS = 30L
private const val MAX_SERVER_SECONDS = Long.MAX_VALUE / 1000
private val throttled = setOf("rate_limit_exceeded", "rate_limit_error", "too_many_requests")
private val quota = listOf("quota", "billing", "credit", "balance", "spend", "usage_limit", "usage limit", "daily", "per day", "monthly")

internal fun etaHttpFailure(status: Int, http: HttpURLConnection): EtaHttpException {
    val wait = try {
        when (status) {
            429 -> http.throttleDelay()
            in 500..599 -> http.retryHeaderDelay()
            else -> null
        }
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }
    return EtaHttpException(status, wait?.takeIf { it <= MAX_RETRY_SECONDS * 1000 }, wait)
}

private fun HttpURLConnection.retryHeaderDelay(): Long? {
    val header = getHeaderField("Retry-After")?.trim()
    return when {
        header == null -> null
        header.all { it in '0'..'9' } -> (header.toLongOrNull()?.takeIf { it <= MAX_SERVER_SECONDS } ?: return null) * 1000
        else -> {
            val date = getHeaderFieldDate("Retry-After", -1L)
            if (date < 0) return null
            (date - System.currentTimeMillis()).coerceAtLeast(0L)
        }
    }
}

private fun HttpURLConnection.throttleDelay(): Long? {
    val wait = retryHeaderDelay()
    val bytes = errorStream?.use { it.readUpTo(MAX_ERROR_BYTES + 1) } ?: return wait
    if (bytes.size > MAX_ERROR_BYTES) return null
    val body = bytes.decodeToString().lowercase()
    if (quota.any(body::contains)) return null
    if (wait != null || body.isBlank()) return wait
    val root = JSONObject(body)
    val error = root.optJSONObject("error") ?: root
    return if (error.optString("code") in throttled || error.optString("type") in throttled) 0L else null
}
