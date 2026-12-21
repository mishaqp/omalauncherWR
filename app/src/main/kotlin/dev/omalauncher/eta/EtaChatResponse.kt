package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.system.readUpTo
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

private const val MAX_CHAT_RESPONSE = 1_048_576

internal suspend fun readEtaChatResponse(stream: InputStream, contentType: String?, expectUsage: Boolean = false, onText: suspend (String) -> Unit): JSONObject {
    val bytes = stream.buffered().useProviderInput { input ->
        input.mark(512)
        var first = input.read()
        if (first == 0xef && input.read() == 0xbb && input.read() == 0xbf) first = input.read()
        var skipped = 0
        while (first in 0..32 && skipped++ < 500) first = input.read()
        input.reset()
        val json = when (first) {
            '{'.code -> true
            ':'.code, 'd'.code, 'e'.code, 'i'.code, 'r'.code -> false
            -1 -> throw java.io.EOFException("Provider stream was empty")
            '<'.code -> throw EtaResponseFailure(EtaDiagnosticsIssue.Protocol, "Expected a chat response")
            else -> contentType?.substringBefore(';')?.trim().equals("application/json", ignoreCase = true)
        }
        if (!json) return readEtaTurn(input, expectUsage, onText)
        input.readUpTo(MAX_CHAT_RESPONSE + 1)
    }
    currentCoroutineContext().ensureActive()
    checkResponseSize(bytes.size <= MAX_CHAT_RESPONSE)
    val message = try {
        chatResponse(bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF"))
    } catch (_: JSONException) {
        throw IOException("Invalid provider response")
    }
    val text = message.getString("content")
    if (text.isNotEmpty()) onText(text)
    return message
}

internal fun etaProviderObject(json: String): JSONObject {
    val parser = JSONTokener(json)
    val root = parser.nextValue() as? JSONObject ?: throw IOException("Invalid provider response")
    require(parser.nextClean() == '\u0000' && '\u0000' !in json) { "Invalid provider response" }
    return root
}

private fun chatResponse(json: String): JSONObject {
    val root = etaProviderObject(json)
    val choice = root.optJSONArray("choices")?.optJSONObject(0)
    val source = choice?.optJSONObject("message") ?: throw IOException("Provider did not return a message")
    val reason = choice.opt("finish_reason") as? String ?: throw IOException("Provider response ended before completion")
    if (!root.isNull("error") || !choice.isNull("error") || !source.isNull("error") ||
        reason !in setOf("stop", "end_turn", "completed", "tool_calls", "tool_use", "length", "max_tokens", "max_output_tokens")) {
        throw EtaResponseFailure(EtaDiagnosticsIssue.ProviderRejected, "The provider stopped this response")
    }
    require(source.optString("role", "assistant") == "assistant") { "Invalid provider message role" }
    val refusal = !source.isNull("refusal")
    val content = (source.opt("content") as? String).orEmpty()
    val explanation = (source.opt("refusal") as? String).orEmpty()
    require(content.length <= 64 * 1024 && explanation.length <= 64 * 1024) { "Provider text exceeded 64 KiB" }
    val text = content.ifBlank { explanation }
    val calls = AgentConversationCodec.parseToolCalls(source)
    require(source.isNull("tool_calls") || source.optJSONArray("tool_calls") != null) { "Invalid provider tool calls" }
    require(calls.isNotEmpty() || reason !in setOf("tool_calls", "tool_use")) { "Provider returned an incomplete tool-call batch" }
    if (calls.isEmpty() && text.isBlank()) throw emptyChatReply(reason, refusal)
    val message = JSONObject().put("role", "assistant").put("content", text).put("finish_reason", reason)
    message.putOpt(ETA_TOKENS, root.reportedTokens())
    message.putOpt(ETA_USAGE, root.tokenBreakdown()?.encode())
    if (refusal) message.put("refusal", true)
    if (calls.isNotEmpty()) {
        require(!refusal && calls.distinctBy { it.id }.size == calls.size) { "Invalid provider tool calls" }
        val normalized = JSONArray()
        for (call in calls) {
            require(call.raw.optString("type", "function") == "function" && call.argumentsJson.isNotBlank()) {
                "Provider returned an incomplete tool call"
            }
            val function = JSONObject().put("name", call.name).put("arguments", call.argumentsJson)
            val item = JSONObject().put("type", "function").put("id", call.id).put("function", function)
            call.raw.optJSONObject("extra_content")?.let { item.put("extra_content", it) }
            normalized.put(item)
        }
        message.put("tool_calls", normalized)
        val reasoning = if (source.opt("reasoning_content") is String) "reasoning_content" else "reasoning"
        (source.opt(reasoning) as? String)?.let { message.put(reasoning, it) }
        source.optJSONArray("reasoning_details")?.let { message.put("reasoning_details", it) }
    }
    return message
}
