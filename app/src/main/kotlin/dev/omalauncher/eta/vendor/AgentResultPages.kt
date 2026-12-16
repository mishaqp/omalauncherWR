package dev.omalauncher.eta.vendor

import dev.omalauncher.eta.EtaMessage
import dev.omalauncher.eta.EtaToolResult
import dev.omalauncher.eta.EtaToolSpec
import dev.omalauncher.eta.etaTextPrefix
import org.json.JSONException
import org.json.JSONObject

internal const val RESULT_READER = "eta_read_result"

internal class EtaResultPages {
    private val outputs = linkedMapOf<String, String>()
    private var chars = 0

    val available get() = outputs.isNotEmpty()

    fun remember(id: String, body: String) {
        if (body.length > MAX_CHARS || id in outputs) return
        outputs[id] = body
        chars += body.length
        while (chars > MAX_CHARS || outputs.size > 256) chars -= requireNotNull(outputs.remove(outputs.keys.first())).length
    }

    fun read(args: JSONObject): EtaToolResult {
        val id = args.opt("id") as? String
        val offset = if (args.has("offset")) args.opt("offset") as? Int else 0
        val body = id?.let(outputs::get)
        if (body == null || offset == null || offset !in body.indices || body[offset].isLowSurrogate()) {
            return EtaToolResult("Result unavailable at this offset. Verify changes with a read-only tool.", isError = true)
        }
        val text = body.substring(offset, minOf(body.length, offset + PAGE + 1)).etaTextPrefix(PAGE)
        val next = (offset + text.length).takeIf { it < body.length }
        return EtaToolResult(JSONObject().put("text", text).putOpt("nextOffset", next).toString())
    }

    companion object {
        private const val MAX_CHARS = 1024 * 1024
        private const val PAGE = 4096
        val spec = EtaToolSpec(RESULT_READER,
            "Read a saved tool response from this task without executing it again. Pass its details ID and offset 0, then nextOffset when present.",
            JSONObject("""{"type":"object","properties":{"id":{"type":"string"},"offset":{"type":"integer","minimum":0}},"required":["id","offset"],"additionalProperties":false}"""))
    }
}

internal fun etaToolSummary(id: String, text: String): String {
    val body = try { JSONObject(text) } catch (_: JSONException) { null }
    val raw = body?.opt("result")?.toString() ?: text
    val summary = JSONObject().put("result", raw.etaTextPrefix(320)).put("details", id).put("truncated", true)
    for (field in listOf("ok", "code", "hint")) summary.putOpt(field, body?.opt(field))
    return summary.toString()
}

internal fun EtaMessage.forProviderWindow(): EtaMessage {
    val raw = providerMessage ?: return this
    if (role != "tool" || raw.length < 1024) return this
    val id = try { JSONObject(raw).getString("tool_call_id") } catch (_: JSONException) { return this }
    val summary = if (text.length > 1024) etaToolSummary(id, text) else text
    return copy(text = summary, providerMessage = AgentConversationCodec.toolResultMessage(id, summary).toString())
}
