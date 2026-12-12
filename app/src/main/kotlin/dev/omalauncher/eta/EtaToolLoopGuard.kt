package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_TOOL_LOOP = "tool_loop"

internal fun etaToolFingerprint(arguments: JSONObject): String {
    val parts = JSONArray()
    for (key in arguments.keys().asSequence().sorted()) parts.put(key).put(arguments.get(key))
    return sha256Hex(parts.toString().toByteArray())
}

internal class EtaToolLoopGuard {
    private val lastError = mutableMapOf<String, String>()
    private val blocked = mutableSetOf<String>()
    private var blockedBatches = 0

    fun blocked(key: String) = key in blocked

    fun record(key: String, name: String, result: EtaToolResult): Boolean {
        if (!result.isError) {
            lastError.clear()
            blocked.clear()
            return false
        }
        val error = sha256Hex(result.text.toByteArray())
        val repeated = lastError.put(key, error) == error
        if (repeated || name in MUTATING_TOOLS) blocked += key
        return key in blocked
    }

    fun stopAfterBatch(allBlocked: Boolean): Boolean {
        blockedBatches = if (allBlocked) blockedBatches + 1 else 0
        return blockedBatches >= 2
    }

    private companion object {
        val MUTATING_TOOLS = setOf("owl_write", "arch_write_file", "arch_run", "arch_install_package", "arch_open_app")
    }
}

internal class EtaCommandLoopGuard {
    private var previous: Pair<String, String>? = null
    private val ids = mutableSetOf<String>()

    fun reset() {
        previous = null
        ids.clear()
    }

    fun stopAfterCompletion(id: String, request: String?, failure: String?): Boolean {
        if (request.isNullOrBlank() || failure.isNullOrBlank()) {
            reset()
            return false
        }
        val signature = request to sha256Hex(failure.toByteArray())
        if (signature != previous) {
            previous = signature
            ids.clear()
        }
        ids += id
        return ids.size >= 4
    }
}
