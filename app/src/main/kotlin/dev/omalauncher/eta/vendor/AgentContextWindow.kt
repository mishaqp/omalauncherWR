package dev.omalauncher.eta.vendor

import dev.omalauncher.eta.EtaMessage
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONException
import dev.omalauncher.eta.etaTextPrefix

private const val HISTORY_BYTES = 224 * 1024

internal fun etaProviderWindow(messages: JSONArray) = etaProviderWindow(messages, EtaResultPages())

internal fun etaProviderWindow(messages: JSONArray, details: EtaResultPages, anchor: JSONObject? = null): JSONArray {
    val request = (messages.length() - 1 downTo 0).firstOrNull {
        val row = messages.getJSONObject(it)
        if (anchor == null) row.getString("role") == "user" else row === anchor
    } ?: -1
    val cut = messages.cutoff(request)
    if (cut == 0) return messages
    if (cut <= request) return messages.omitBefore(cut, request)
    val compact = JSONArray()
    for (i in 0 until messages.length()) {
        val row = messages.getJSONObject(i)
        val text = row.opt("content") as? String
        if (i > request && i < cut && row.optString("role") == "tool" && text != null &&
            (text.length > 4096 || cut == messages.length() && text.length > 256)) {
            val id = row.getString("tool_call_id")
            details.remember(id, text)
            compact.put(AgentConversationCodec.toolResultMessage(id, etaToolSummary(id, text)))
        } else compact.put(row)
    }
    val start = compact.cutoff(request)
    if (start == 0) return compact
    val window = compact.omitBefore(start, request)
    if (start == compact.length()) {
        val lastAssistant = (start - 1 downTo request + 1).firstOrNull {
            compact.getJSONObject(it).optString("role") == "assistant"
        } ?: return window
        val calls = AgentConversationCodec.parseToolCalls(compact.getJSONObject(lastAssistant))
        if (calls.isNotEmpty()) window.put(etaReceiptDigest(calls) { i ->
            compact.optJSONObject(lastAssistant + 1 + i)?.optString("content")
        })
    }
    return window
}

private fun etaReceiptDigest(calls: List<ToolCall>, output: (Int) -> String?): JSONObject {
    val receipts = JSONArray()
    for ((i, call) in calls.withIndex()) {
        val text = output(i)
        val record = try { text?.let { JSONObject(it) } } catch (_: JSONException) { null }
        val row = JSONObject().put("tool", call.name).put("id", call.id)
        row.putOpt("ok", record?.opt("ok")).putOpt("code", record?.opt("code"))
        row.put("result", (record?.optString("result") ?: text ?: "OUTCOME_UNKNOWN").etaTextPrefix(120))
        receipts.put(row)
    }
    fun digest() = JSONObject().put("role", "assistant").put("content", JSONObject().put("tool_results", receipts).toString())
    val full = digest()
    if (full.toString().encodeToByteArray().size <= 96 * 1024) return full
    for (i in calls.indices) {
        val row = receipts.getJSONObject(i)
        row.remove("result")
        if (JSONObject.quote(calls[i].id).encodeToByteArray().size > 256) row.remove("id")
    }
    return digest()
}

internal fun etaDigestTurn(turn: List<EtaMessage>): List<EtaMessage>? {
    val start = turn.indexOfLast { it.role == "assistant" && it.providerMessage != null }
    if (start <= 0) return null
    val assistant = turn[start]
    val calls = try {
        AgentConversationCodec.parseToolCalls(JSONObject(assistant.providerMessage ?: return null))
    } catch (_: JSONException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (calls.isEmpty()) return null
    val digest = etaReceiptDigest(calls) { i ->
        turn.getOrNull(start + 1 + i)?.takeIf {
            it.role == "tool" && it.providerOrigin == assistant.providerOrigin && it.providerProfileKey == assistant.providerProfileKey
        }?.text
    }
    return listOf(turn.first(), assistant.copy(text = "", providerMessage = digest.toString()))
}

private fun JSONArray.cutoff(request: Int): Int {
    var remaining = HISTORY_BYTES
    var keepFrom = length()
    for (index in length() - 1 downTo 0) {
        val row = getJSONObject(index)
        val role = row.getString("role")
        if (role.isInstruction()) continue
        if (index != request) {
            remaining -= row.toString().encodeToByteArray().size + 1
            if (remaining < 0) return keepFrom
        }
        if (role == "user" || index > request && role == "assistant") keepFrom = index
    }
    return 0
}

private fun String.isInstruction() = this == "system" || this == "developer"

private fun JSONArray.omitBefore(keepFrom: Int, request: Int): JSONArray {
    val result = JSONArray()
    for (index in 0 until keepFrom) {
        val row = getJSONObject(index)
        val role = row.getString("role")
        if (role.isInstruction() || index == request || index > request && role == "user") result.put(row)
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
        if (message.role == "assistant" || message.liveClarification) {
            batches.addLast(mutableListOf())
            batchBytes = 0
        }
        val row = if (batchBytes + message.cost() > 512 * 1024) message.forProviderWindow() else message
        batches.last().add(row)
        val bytes = row.cost()
        retained += bytes
        batchBytes += bytes
        while (batches.size > 1 && (retained > 640 * 1024 || batches.size > 80)) {
            val old = batches.removeFirst()
            retained -= old.sumOf { it.cost() }
            val reply = old.first()
            if (reply.liveClarification || reply.text.isNotBlank()) earlier += reply.copy(providerMessage = null)
        }
    }

    private fun EtaMessage.cost() = text.encodeToByteArray().size + (providerMessage?.encodeToByteArray()?.size ?: 0)

    fun snapshot() = buildList {
        addAll(earlier)
        batches.forEach { addAll(it) }
    }
}

internal fun JSONArray.withoutDuplicateResults(): JSONArray {
    var copies: JSONArray? = null
    val known = HashMap<String, String>()
    for (i in length() - 1 downTo 0) {
        val row = getJSONObject(i)
        if (row.optString("role") == "user") break
        if (row.optString("role") != "tool") continue
        val body = row.opt("content") as? String ?: continue
        if (body.length < 2048) continue
        val id = row.optString("tool_call_id")
        if (id.isEmpty() || id.length > 256) continue
        val latest = known.putIfAbsent(body, id) ?: continue
        val receipt = try { JSONObject(body) } catch (_: JSONException) { continue }
        if (receipt.opt("ok") != true || receipt.has("code") || receipt.has("hint")) continue
        val target = copies ?: JSONArray().also { copy ->
            for (index in 0 until length()) copy.put(get(index))
            copies = copy
        }
        val pointer = JSONObject().put("ok", true).put("identical_result_in_tool_call", latest)
        target.put(i, AgentConversationCodec.toolResultMessage(id, pointer.toString()))
    }
    return copies ?: this
}
