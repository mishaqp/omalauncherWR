package dev.omalauncher.eta

import androidx.annotation.MainThread
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

@MainThread
internal class EtaApiModelCache(
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val fetch: suspend (EtaProviderId, String?, String) -> List<String> = ::etaFetchApiModels,
) {
    private class Entry(val saved: Long, val models: List<String>)
    private val catalogues = LinkedHashMap<String, Entry>(4, .75f, true)

    suspend fun load(provider: EtaProviderId, address: String?, apiKey: String, refresh: Boolean = false): List<String> {
        val base = etaApiBase(provider, address)
        val key = sha256Hex("${provider.name}\u0000$base\u0000$apiKey".toByteArray())
        val cached = catalogues[key]
        if (!refresh && cached != null && nowMillis() - cached.saved in 0L until 180_000L) return cached.models
        catalogues.remove(key)
        val models = fetch(provider, address, apiKey)
        currentCoroutineContext().ensureActive()
        if (models.size in 1..2048 && models.sumOf { it.length } <= 64 * 1024) {
            catalogues[key] = Entry(nowMillis(), models)
            if (catalogues.size > 4) catalogues.remove(catalogues.keys.first())
        }
        return models
    }
}
