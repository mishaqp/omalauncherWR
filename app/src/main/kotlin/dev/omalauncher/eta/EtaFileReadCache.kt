package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONObject

internal class EtaFileReadCache<K> {
    private val sent = linkedMapOf<K, String>()

    @Synchronized
    fun unchanged(key: K, response: String, forceRead: Boolean): Boolean {
        if (response.length !in 1024..64 * 1024) {
            sent.remove(key)
            return false
        }
        val digest = sha256Hex(response.toByteArray())
        if (!forceRead && sent[key] == digest) return true
        sent.remove(key)
        sent[key] = digest
        if (sent.size > 8) sent.remove(sent.keys.first())
        return false
    }

    companion object {
        const val REUSE = "Same content as earlier in this request. Set forceRead=true to receive it again."
    }
}

internal fun JSONObject.forceRead(): Boolean {
    require(!has("forceRead") || opt("forceRead") is Boolean) { "forceRead must be a boolean." }
    return optBoolean("forceRead")
}
