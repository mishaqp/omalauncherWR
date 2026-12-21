package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_TOOL_LOOP = "tool_loop"

private fun canonicalArgument(value: Any, depth: Int = 0): Any {
    if (depth > 48) return JSONArray().put("nested").put(value.toString())
    return when (value) {
        is JSONObject -> JSONArray().apply {
            put("object")
            for (key in value.keys().asSequence().sorted()) put(key).put(canonicalArgument(value.get(key), depth + 1))
        }
        is JSONArray -> JSONArray().apply {
            put("array")
            for (index in 0 until value.length()) put(canonicalArgument(value.get(index), depth + 1))
        }
        else -> value
    }
}

internal fun etaToolFingerprint(arguments: JSONObject): String {
    val parts = JSONArray()
    for (key in arguments.keys().asSequence().sorted()) parts.put(key).put(canonicalArgument(arguments.get(key)))
    return sha256Hex(parts.toString().toByteArray())
}

internal fun etaCallKey(name: String, arguments: JSONObject, workspace: String? = null): String {
    val shell = name == "arch_run" || name == ANDROID_ROOT_RUN
    val implicitCwd = (name == "arch_run" || name == "arch_write_file") &&
        workspace != null && arguments.opt("cwd") == workspace
    val args = if (implicitCwd || shell && arguments.has("timeoutSeconds")) {
        JSONObject(arguments.toString()).apply {
            if (shell) remove("timeoutSeconds")
            if (implicitCwd) remove("cwd")
        }
    } else arguments
    return name + ":" + etaToolFingerprint(args)
}

private fun String.replayDirectory() = split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/", prefix = "/")

internal class EtaToolLoopGuard {
    private val completed = mutableSetOf<String>()
    private val attempted = mutableSetOf<String>()
    private val rejectedWidgets = mutableSetOf<String>()
    val requiresReview get() = uncertain || rejectedWidgets.isNotEmpty()
    var uncertain = false
        private set
    private val lastError = mutableMapOf<String, String>()
    private val blocked = mutableSetOf<String>()
    private var blockedBatches = 0
    private var unchangedBatches = 0
    private val recent = ArrayDeque<Set<String>>()

    fun observation(key: String, result: String) = key + ":" + sha256Hex(result.toByteArray())

    fun suggestAlternative(results: Set<String>): Boolean =
        unchangedBatches == 3 && results.isNotEmpty() && results.all { sample -> recent.any { sample in it } }

    fun stalled(results: Set<String>): Boolean {
        val changed = results.any { sample -> recent.none { sample in it } }
        if (recent.size == 8) recent.removeFirst()
        recent.addLast(results)
        unchangedBatches = if (changed) 0 else unchangedBatches + 1
        return unchangedBatches >= 8
    }

    fun blocked(key: String) = key in blocked

    fun callKey(name: String, arguments: JSONObject, workspace: String?): String {
        val original = etaCallKey(name, arguments, workspace)
        if (name != "arch_run" && name != ANDROID_ROOT_RUN && name != "arch_write_file") return original
        val requested = arguments.opt("cwd") as? String ?: return original
        if (requested == workspace && name != ANDROID_ROOT_RUN) return original
        val dir = try {
            EtaWorkspace.cwd(workspace, requested)?.replayDirectory() ?: return original
        } catch (_: IllegalArgumentException) {
            return original
        }
        val cwd = dir.takeUnless { it == (workspace ?: EtaWorkspace.HOME).replayDirectory() }
        if (cwd == requested) return original
        val canonical = etaCallKey(name, JSONObject(arguments.toString()).put("cwd", cwd))
        if (original in completed) remember(canonical)
        if (original in attempted) remember(canonical, attempted)
        return canonical
    }

    fun replayCode(key: String, name: String) = when {
        name !in MUTATING_TOOLS -> null
        key in completed -> "ALREADY_EXECUTED"
        key in attempted -> "PREVIOUS_ATTEMPT"
        uncertain -> "OUTCOME_UNKNOWN"
        else -> null
    }

    private fun remember(key: String, target: MutableSet<String> = completed) {
        if (target.size < 512) target += key else if (key !in target) uncertain = true
    }

    fun receipt(key: String, name: String, result: JSONObject?) {
        if (name !in MUTATING_TOOLS) return
        val payload = result?.optJSONObject("result")
        when {
            result == null || result.opt("ok") !is Boolean ||
                result.optString("code") in setOf("TOOL_ERROR", "TOOL_INTERRUPTED", "OUTCOME_UNKNOWN") ||
                payload?.optBoolean("timedOut") == true -> uncertain = true
            name == "owl_write" && payload?.optString("diskStatus") == "verified" -> {
                val widget = sha256Hex(payload.optString("file", key).toByteArray())
                if (payload.optString("launcherStatus") == "error") {
                    remember(widget, rejectedWidgets)
                    remember(key, attempted)
                } else if (result.optBoolean("ok")) {
                    rejectedWidgets.remove(widget)
                    remember(key)
                }
            }
            result.optString("code") == "PREVIOUS_ATTEMPT" ||
                (name == "arch_run" || name == ANDROID_ROOT_RUN) && payload?.optInt("exitCode", 0)?.let { it != 0 } == true ->
                remember(key, attempted)
            result.optBoolean("ok") || result.optString("code") == "ALREADY_EXECUTED" -> remember(key)
        }
    }

    fun checkpoint(messages: List<EtaMessage>): List<EtaMessage> {
        if (completed.isEmpty() && attempted.isEmpty() && !requiresReview) return messages
        val index = messages.indexOfLast {
            it.role == "assistant" && it.providerMessage != null || it.role == "user" && it.liveClarification
        }
        if (index < 0) return messages
        val message = messages[index]
        val raw = if (message.role == "user") JSONObject() else JSONObject(checkNotNull(message.providerMessage))
        raw.put("_eta_done", JSONArray(completed.toList())).put("_eta_uncertain", uncertain)
            .put("_eta_attempted", JSONArray(attempted.toList()))
            .put("_eta_rejected", JSONArray(rejectedWidgets.toList()))
        return messages.toMutableList().apply { set(index, message.copy(providerMessage = raw.toString())) }
    }

    fun restoreCheckpoint(raw: JSONObject) {
        if (raw.optBoolean("_eta_uncertain")) uncertain = true
        fun restore(name: String, target: MutableSet<String>) {
            val keys = raw.optJSONArray(name) ?: return
            for (i in 0 until keys.length()) remember(keys.getString(i), target)
        }
        restore("_eta_done", completed)
        restore("_eta_attempted", attempted)
        restore("_eta_rejected", rejectedWidgets)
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
