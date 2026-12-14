package dev.omalauncher.eta.vendor

import dev.omalauncher.eta.EtaMessage
import org.json.JSONArray
import org.json.JSONObject

private const val HISTORY_BYTES = 224 * 1024
private const val OMITTED =
    "Some earlier messages or tool results were omitted to fit this request. " +
    "Check the current state before repeating an action. Request large results in smaller parts."

internal fun etaProviderWindow(messages: JSONArray): JSONArray {
    val newestFirst = messages.length() - 1 downTo 0
    val request = newestFirst.firstOrNull { messages.getJSONObject(it).getString("role") == "user" } ?: -1
    var remaining = HISTORY_BYTES
    var keepFrom = messages.length()
    for (index in newestFirst) {
        val row = messages.getJSONObject(index)
        val role = row.getString("role")
        if (role.isInstruction()) continue
        if (index != request) {
            remaining -= row.toString().encodeToByteArray().size + 1
            if (remaining < 0) return messages.omitBefore(keepFrom, request)
        }
        if (role == "user" || index > request && role == "assistant") keepFrom = index
    }
    return messages
}

private fun String.isInstruction() = this == "system" || this == "developer"

private fun JSONArray.omitBefore(keepFrom: Int, request: Int): JSONArray {
    val result = JSONArray()
    var noted = false
    for (index in 0 until keepFrom) {
        val row = getJSONObject(index)
        when {
            row.getString("role") == "system" && row.optString("content") == OMITTED -> {
                if (!noted) result.put(row)
                noted = true
            }
            row.getString("role").isInstruction() || index == request -> result.put(row)
            !noted -> {
                result.put(JSONObject().put("role", "system").put("content", OMITTED))
                noted = true
            }
        }
    }
    for (index in keepFrom until length()) result.put(getJSONObject(index))
    return result
}

internal class EtaApiTranscript {
    private val earlier = mutableListOf<EtaMessage>()
    private val batches = ArrayDeque<MutableList<EtaMessage>>()
    private var retained = 0
    private var batchBytes = 0

    fun add(message: EtaMessage) {
        if (message.role == "assistant") {
            batches.addLast(mutableListOf())
            batchBytes = 0
        }
        val row = if (message.role == "tool" && batchBytes > HISTORY_BYTES && message.text.length > 1024) {
            val result = JSONObject(message.text)
            val compact = JSONObject().put("ok", result.optBoolean("ok")).put("omitted", true)
                .put("result", "Large output omitted from history. Verify current state before retrying.").toString()
            val id = JSONObject(requireNotNull(message.providerMessage)).getString("tool_call_id")
            message.copy(text = compact, providerMessage = AgentConversationCodec.toolResultMessage(id, compact).toString())
        } else message
        batches.last().add(row)
        val bytes = row.cost()
        retained += bytes
        batchBytes += bytes
        while (batches.size > 1 && (retained > HISTORY_BYTES || batches.size > 80)) {
            val old = batches.removeFirst()
            retained -= old.sumOf { it.cost() }
            val reply = old.first()
            if (reply.text.isNotBlank()) earlier += reply.copy(providerMessage = null)
        }
    }

    private fun EtaMessage.cost() = text.encodeToByteArray().size + (providerMessage?.encodeToByteArray()?.size ?: 0)

    fun snapshot() = buildList {
        addAll(earlier)
        batches.forEach { addAll(it) }
    }
}
