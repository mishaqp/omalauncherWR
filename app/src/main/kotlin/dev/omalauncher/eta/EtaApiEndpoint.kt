package dev.omalauncher.eta

import dev.omalauncher.system.readUpTo
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

internal const val ETA_API_URL_LIMIT = 1024
private const val CATALOG_BYTES = 4 * 1024 * 1024
private val pathSegment = Regex("[a-zA-Z0-9._~:@+-]+")
private val loopback = setOf("localhost", "127.0.0.1", "[::1]")

internal val EtaConfig.isLoopbackEndpoint: Boolean
    get() = provider == EtaProviderId.CUSTOM && baseUrl != null &&
        runCatching { URI(baseUrl).host?.lowercase(Locale.ROOT) in loopback }.getOrDefault(false)

internal fun etaNormalizeBaseUrl(value: String): String? {
    val input = value.trim()
    if (input.length !in 1..ETA_API_URL_LIMIT || input.any { it.isWhitespace() || it.isISOControl() }) return null
    val uri = runCatching { URI(input) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
    if (scheme != "https" && !(scheme == "http" && host in loopback)) return null
    if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null || uri.rawAuthority.endsWith(':')) return null
    if (uri.port != -1 && uri.port !in 1..65535) return null
    val port = when {
        uri.port < 0 || scheme == "https" && uri.port == 443 || scheme == "http" && uri.port == 80 -> ""
        else -> ":${uri.port}"
    }
    val raw = uri.rawPath.trimEnd('/')
    val path = when {
        raw.endsWith("/chat/completions") -> raw.removeSuffix("/chat/completions")
        raw.endsWith("/models") -> raw.removeSuffix("/models")
        else -> raw
    }.ifEmpty { "/v1" }
    if (path.endsWith("/models") || path.endsWith("/chat/completions")) return null
    if (path.drop(1).split('/').any { it == "." || it == ".." || !pathSegment.matches(it) }) return null
    return "$scheme://$host$port$path".takeIf { it.length <= ETA_API_URL_LIMIT }
}

internal fun etaApiBase(provider: EtaProviderId, baseUrl: String?): String =
    if (provider == EtaProviderId.CUSTOM) requireNotNull(baseUrl?.let(::etaNormalizeBaseUrl)) { "Invalid API base URL" }
    else requireNotNull(provider.completionsUrl).removeSuffix("/chat/completions")

internal fun etaApiModels(json: JSONObject): List<String> {
    val data = json.getJSONArray("data")
    return buildSet {
        for (index in 0 until data.length()) {
            val id = data.optJSONObject(index)?.opt("id") as? String ?: continue
            if (id.length in 1..ETA_MODEL_ID_LIMIT && id.none { it.isISOControl() || it.isWhitespace() }) add(id)
        }
    }.sortedWith(String.CASE_INSENSITIVE_ORDER)
}

internal suspend fun etaFetchApiModels(
    provider: EtaProviderId,
    baseUrl: String?,
    apiKey: String,
): List<String> = withTimeout(20_000) {
    val base = etaApiBase(provider, baseUrl)
    require(apiKey.length <= ETA_KEY_LIMIT && apiKey.all { it.code in 33..126 })
    require(apiKey.isEmpty() || apiKey !in base)
    val http = URL("$base/models").openConnection() as HttpURLConnection
    coroutineScope {
        val closer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                http.disconnect()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                http.instanceFollowRedirects = false
                http.useCaches = false
                http.connectTimeout = 8_000
                http.readTimeout = 12_000
                http.requestMethod = "GET"
                if (apiKey.isNotEmpty()) http.setRequestProperty("Authorization", "Bearer $apiKey")
                http.setRequestProperty("Accept", "application/json")
                val status = http.responseCode
                if (status !in 200..299) throw EtaHttpException(status)
                val bytes = http.inputStream.use { it.readUpTo(CATALOG_BYTES + 1) }
                currentCoroutineContext().ensureActive()
                require(bytes.size <= CATALOG_BYTES) { "Model catalogue is too large" }
                etaApiModels(JSONObject(bytes.decodeToString())).filterNot { apiKey.isNotEmpty() && apiKey in it }
            }
        } finally {
            closer.cancel()
        }
    }
}
