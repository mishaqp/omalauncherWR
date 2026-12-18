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

internal fun etaCallKey(name: String, arguments: JSONObject): String {
    val args = if ((name == "arch_run" || name == ANDROID_ROOT_RUN) && arguments.has("timeoutSeconds")) {
        JSONObject(arguments.toString()).also { it.remove("timeoutSeconds") }
    } else arguments
    return name + ":" + etaToolFingerprint(args)
}

internal class EtaToolLoopGuard {
    private val completed = mutableSetOf<String>()
    private var uncertain = false
    private val lastError = mutableMapOf<String, String>()
    private val blocked = mutableSetOf<String>()
    private var blockedBatches = 0
    private var unchangedBatches = 0
    private val recent = ArrayDeque<Set<String>>()

    fun observation(key: String, result: String) = key + ":" + sha256Hex(result.toByteArray())

    fun stalled(results: Set<String>): Boolean {
        val changed = results.any { sample -> recent.none { sample in it } }
        if (recent.size == 8) recent.removeFirst()
        recent.addLast(results)
        unchangedBatches = if (changed) 0 else unchangedBatches + 1
        return unchangedBatches >= 8
    }

    fun blocked(key: String) = key in blocked

    fun replayCode(key: String, name: String) = when {
        name !in MUTATING_TOOLS -> null
        key in completed -> "ALREADY_EXECUTED"
        uncertain -> "OUTCOME_UNKNOWN"
        else -> null
    }

    private fun remember(key: String) {
        if (completed.size < 512) completed += key else if (key !in completed) uncertain = true
    }

    fun receipt(key: String, name: String, result: JSONObject?) {
        if (name !in MUTATING_TOOLS) return
        when {
            result == null || result.optString("code") in setOf("TOOL_ERROR", "TOOL_INTERRUPTED", "OUTCOME_UNKNOWN") ||
                result.optJSONObject("result")?.optBoolean("timedOut") == true -> uncertain = true
            result.optBoolean("ok") || result.optString("code") == "ALREADY_EXECUTED" -> remember(key)
        }
    }

    fun checkpoint(messages: List<EtaMessage>): List<EtaMessage> {
        if (completed.isEmpty() && !uncertain) return messages
        val index = messages.indexOfLast { it.role == "assistant" && it.providerMessage != null }
        if (index < 0) return messages
        val message = messages[index]
        val raw = JSONObject(checkNotNull(message.providerMessage))
            .put("_eta_done", JSONArray(completed.toList())).put("_eta_uncertain", uncertain)
        return messages.toMutableList().apply { set(index, message.copy(providerMessage = raw.toString())) }
    }

    fun restoreCheckpoint(raw: JSONObject) {
        if (raw.optBoolean("_eta_uncertain")) uncertain = true
        val keys = raw.optJSONArray("_eta_done") ?: return
        for (i in 0 until keys.length()) remember(keys.getString(i))
    }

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
        val MUTATING_TOOLS = setOf(ANDROID_ACTION, ANDROID_ROOT_RUN, "workspace_change", "owl_write", "arch_write_file", "arch_run", "arch_install_package", "arch_open_app", "android_open_app")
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
