/*
 * Copyright © 2026 蛮吉 (Mangi-11). Adapted from Eta v4.0.0.
 * https://github.com/Mangi-11/Eta/tree/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/openai
 * SPDX-License-Identifier: GPL-3.0-only
 * Omalauncher Personal modification, 2026-12-03.
 */
package dev.omalauncher.eta

import java.io.IOException
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal const val ETA_CODEX_OUTPUT = "_eta_codex_output"

internal fun etaCodexRequest(
    model: String,
    messages: JSONArray,
    tools: JSONArray,
    publicSummary: Boolean = false,
    effort: EtaReasoningEffort? = null,
): JSONObject {
    val input = JSONArray()
    val instructions = mutableListOf<String>()
    for (index in 0 until messages.length()) {
        val message = messages.getJSONObject(index)
        val content = message.opt("content")
        when (val role = message.getString("role")) {
            "system", "developer" -> if (content is String && content.isNotBlank()) instructions += content
            "user" -> input.put(JSONObject().put("type", "message").put("role", "user").put("content", convertUserContent(content)))
            "tool" -> input.put(JSONObject().put("type", "function_call_output")
                .put("call_id", message.getString("tool_call_id")).put("output", message.optString("content")))
            "assistant" -> {
                val items = message.optJSONArray(ETA_CODEX_OUTPUT)
                val text = (content as? String)?.takeIf(String::isNotBlank)
                if (items != null) {
                    var missing = text?.takeUnless { items.hasCodexReply() }
                    for (i in 0 until items.length()) {
                        val item = items.getJSONObject(i)
                        if (missing != null && item.optString("type") == "function_call") {
                            input.put(codexAssistantMessage(missing))
                            missing = null
                        }
                        input.put(item)
                    }
                    if (missing != null) input.put(codexAssistantMessage(missing))
                } else {
                    if (text != null) input.put(codexAssistantMessage(text))
                    val calls = message.optJSONArray("tool_calls") ?: continue
                    for (i in 0 until calls.length()) {
                        val call = calls.getJSONObject(i)
                        val function = call.getJSONObject("function")
                        input.put(JSONObject().put("type", "function_call").put("call_id", call.getString("id"))
                            .put("name", function.getString("name")).put("arguments", function.getString("arguments")))
                    }
                }
            }
            else -> throw IOException("Unsupported conversation role: " + role.take(32))
        }
    }
    val schema = JSONArray()
    for (index in 0 until tools.length()) {
        val function = tools.getJSONObject(index).getJSONObject("function")
        schema.put(JSONObject().put("type", "function").put("name", function.getString("name"))
            .put("description", function.optString("description"))
            .put("parameters", function.optJSONObject("parameters") ?: JSONObject()).put("strict", false))
    }
    return JSONObject().put("model", model)
        .put("instructions", instructions.joinToString("\n\n").ifBlank { "Help the user within Omalauncher." })
        .put("input", input).put("stream", true).put("store", false)
        .put("parallel_tool_calls", true)
        .put("include", JSONArray().put("reasoning.encrypted_content"))
        .also { request ->
            if (publicSummary || effort != null) {
                val reasoning = JSONObject()
                if (publicSummary) reasoning.put("summary", "auto")
                if (effort != null) reasoning.put("effort", effort.wire)
                request.put("reasoning", reasoning)
            }
        }
        .also { if (schema.length() > 0) it.put("tools", schema).put("tool_choice", "auto") }
}

private fun codexAssistantMessage(text: String) = JSONObject().put("type", "message").put("role", "assistant").put("content", text)

private fun JSONArray.hasCodexReply(): Boolean {
    for (i in 0 until length()) {
        val item = getJSONObject(i)
        if (item.optString("type") != "message") continue
        val content = item.opt("content")
        if (content is String && content.isNotEmpty()) return true
        if (content is JSONArray) for (j in 0 until content.length()) {
            val part = content.optJSONObject(j) ?: continue
            when (part.optString("type")) {
                "output_text" -> if (part.optString("text").isNotEmpty()) return true
                "refusal" -> if (part.optString("refusal").isNotEmpty()) return true
            }
        }
    }
    return false
}

private fun convertUserContent(raw: Any?): Any {
    if (raw is String) return raw
    val source = raw as? JSONArray ?: return ""
    return JSONArray().also { converted ->
        for (index in 0 until source.length()) {
            val part = source.optJSONObject(index) ?: continue
            when (part.optString("type")) {
                "text", "input_text" -> converted.put(JSONObject().put("type", "input_text").put("text", part.getString("text")))
                "image_url", "input_image" -> {
                    val url = part.optJSONObject("image_url")?.optString("url") ?: part.optString("image_url")
                    if (url.startsWith("data:image/")) converted.put(JSONObject().put("type", "input_image").put("image_url", url))
                }
            }
        }
    }
}

private class CodexStreamParts(private val summary: Boolean, private val emit: suspend (String) -> Unit) {
    private val parts = mutableMapOf<Pair<Int, Int>, StringBuilder>()
    private var length = 0

    suspend fun append(output: Int, part: Int, text: String, complete: Boolean) {
        if (text.isEmpty()) return
        if (summary && (output !in 0..127 || part !in 0..63 || length >= 4096)) return
        val key = output to part
        val prior = parts[key]
        val newText = when {
            !complete || prior == null -> text
            text.startsWith(prior) -> text.substring(prior.length)
            else -> return
        }
        if (newText.isEmpty()) return
        val separator = if (summary && prior == null && parts.isNotEmpty()) "\n" else ""
        val suffix = if (summary) newText.etaTextPrefix((4096 - length - separator.length).coerceAtLeast(0)) else newText
        if (suffix.isEmpty()) return
        if (!summary && length + suffix.length > 64 * 1024) throw IOException("Codex text exceeded 64 KiB")
        (prior ?: StringBuilder().also { parts[key] = it }).append(suffix)
        length += separator.length + suffix.length
        emit(if (separator.isEmpty()) suffix else separator + suffix)
    }
}

internal suspend fun readEtaCodexResponse(
    stream: InputStream,
    onSummary: suspend (String) -> Unit = {},
    onText: suspend (String) -> Unit,
): JSONObject {
    val summaries = CodexStreamParts(summary = true, onSummary)
    val emitted = StringBuilder()
    val answers = CodexStreamParts(summary = false) { delta ->
        emitted.append(delta)
        onText(delta)
    }
    val typedItems = sortedMapOf<Int, JSONObject>()
    var terminal: JSONObject? = null
    var truncated = false
    var startedTool = false
    var refused = false
    readProviderSse(stream, refused = { refused }) { data, atEof ->
        if (data.trim() == "[DONE]") return@readProviderSse false
        val event = try {
            etaProviderObject(data)
        } catch (failure: JSONException) {
            if (atEof && data.trimStart().startsWith('{') && !data.trimEnd().endsWith('}')) return@readProviderSse false
            throw failure
        }
        if (!event.isNull("error")) throw IOException("Codex reported a streaming error")
        when (val type = event.optString("type")) {
            "response.reasoning_summary_text.delta", "response.reasoning_summary_text.done" -> {
                val complete = type.endsWith(".done")
                val text = event.opt(if (complete) "text" else "delta") as? String
                val index = event.optInt("output_index", -1)
                val part = event.optInt("summary_index", -1)
                if (!text.isNullOrEmpty() && index in 0..127 && part in 0..63) {
                    etaProviderProgress()
                    summaries.append(index, part, text, complete)
                }
            }
            "response.output_text.delta", "response.output_text.done", "response.refusal.delta", "response.refusal.done" -> {
                if (type.startsWith("response.refusal.")) refused = true
                val field = when (type) {
                    "response.output_text.done" -> "text"
                    "response.refusal.done" -> "refusal"
                    else -> "delta"
                }
                val value = event.opt(field) as? String ?: return@readProviderSse true
                answers.append(event.optInt("output_index", 0), event.optInt("content_index", 0), value, field != "delta")
            }
            "response.content_part.added", "response.content_part.done" -> {
                if (event.optJSONObject("part")?.optString("type") == "refusal") refused = true
            }
            "response.function_call_arguments.delta", "response.function_call_arguments.done", "response.reasoning_text.delta" -> {
                if (type.startsWith("response.function_call_arguments.")) startedTool = true
                if (event.optInt("output_index", -1) in 0..127 && !(event.opt("delta") as? String).isNullOrEmpty()) etaProviderProgress()
            }
            "response.output_item.added", "response.output_item.done" -> {
                val item = event.getJSONObject("item")
                if (item.optString("type") == "function_call") startedTool = true
                val parts = item.optJSONArray("content")
                if (parts != null && (0 until parts.length()).any { parts.optJSONObject(it)?.optString("type") == "refusal" }) {
                    refused = true
                }
                if (type == "response.output_item.done") {
                    val index = event.getInt("output_index")
                    if (index !in 0..127) throw IOException("Codex returned too many output items")
                    typedItems[index] = item
                }
            }
            "response.completed", "response.done", "response.incomplete" -> {
                val response = event.optJSONObject("response") ?: event
                if (!response.isNull("error")) throw IOException("Codex reported a streaming error")
                val status = response.optString("status", "completed")
                if (type == "response.incomplete" || status != "completed") {
                    if (status != "incomplete" || startedTool || refused ||
                        response.optJSONObject("incomplete_details")?.optString("reason") != "max_output_tokens") {
                        throw IOException("Codex did not complete the response")
                    }
                    truncated = true
                }
                terminal = response
                return@readProviderSse false
            }
            "response.failed", "response.cancelled", "error" ->
                throw IOException("Codex did not complete the response (" + type + ")")
        }
        true
    }
    if (terminal == null) throw EtaResponseFailure(
        if (refused) EtaDiagnosticsIssue.ProviderRejected else EtaDiagnosticsIssue.StreamInterrupted,
        "Codex stream ended before completion",
    )
    val terminalItems = terminal.optJSONArray("output")?.takeIf { it.length() > 0 }
    val raw = terminalItems ?: JSONArray(typedItems.values)
    if (raw.length() > 128) throw IOException("Codex returned too many output items")
    val output = JSONArray()
    val calls = JSONArray()
    val text = StringBuilder()
    fun appendAssistant(item: JSONObject): Boolean {
        if (item.optString("role") != "assistant") throw IOException("Invalid Codex assistant message")
        val parts = item.optJSONArray("content") ?: return false
        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            when (part.optString("type")) {
                "output_text" -> text.append(part.getString("text"))
                "refusal" -> {
                    refused = true
                    text.append(part.getString("refusal"))
                }
            }
            if (text.length > 64 * 1024) throw IOException("Codex text exceeded 64 KiB")
        }
        return true
    }
    for (index in 0 until raw.length()) {
        val item = raw.getJSONObject(index)
        when (item.optString("type")) {
            "reasoning" -> {
                output.put(item)
                val entries = item.optJSONArray("summary")
                if (entries != null) for (part in 0 until minOf(entries.length(), 64)) {
                    val summary = entries.optJSONObject(part) ?: continue
                    if (summary.optString("type") == "summary_text") {
                        (summary.opt("text") as? String)?.let { summaries.append(index, part, it, complete = true) }
                    }
                }
            }
            "message" -> if (appendAssistant(item)) output.put(item)
            "function_call" -> {
                if (truncated) throw IOException("Codex truncated a tool request")
                val id = item.getString("call_id")
                val name = item.getString("name")
                val arguments = item.getString("arguments")
                if (calls.length() >= ETA_MAX_CALLS || !id.matches(Regex("[a-zA-Z0-9_:-]{1,256}")) ||
                    !name.matches(Regex("[a-zA-Z0-9_-]{1,64}")) || arguments.length > 96 * 1024 ||
                    !item.optString("status", "completed").equals("completed")) {
                    throw IOException("Codex returned an invalid tool call")
                }
                calls.put(JSONObject().put("id", id).put("type", "function")
                    .put("function", JSONObject().put("name", name).put("arguments", arguments)))
                output.put(item)
            }
        }
    }
    if (terminalItems != null && text.isEmpty()) {
        for (item in typedItems.values) {
            if (item.optString("type") == "message" && item.optString("status", "completed") == "completed") appendAssistant(item)
        }
        if (!text.startsWith(emitted)) text.clear()
    }
    val completeText = text.toString().ifEmpty { emitted.toString() }
    if (truncated && (refused || completeText.isBlank() || !completeText.startsWith(emitted))) {
        throw IOException("Codex did not provide continuable text")
    }
    if (completeText.isEmpty() && calls.length() == 0) throw IOException("Codex returned an empty answer")
    if (emitted.isEmpty() && completeText.isNotEmpty()) {
        onText(completeText)
    } else if (completeText.length > emitted.length && completeText.startsWith(emitted)) {
        onText(completeText.substring(emitted.length))
    }
    return JSONObject().put("role", "assistant").put("content", completeText)
        .put("finish_reason", when {
            truncated -> "max_output_tokens"
            calls.length() > 0 -> "tool_calls"
            else -> "stop"
        })
        .also {
            it.putOpt(ETA_TOKENS, terminal.reportedTokens())
            it.putOpt(ETA_USAGE, terminal.tokenBreakdown()?.encode())
            if (refused) it.put("refusal", true)
            if (!truncated && output.length() > 0) it.put(ETA_CODEX_OUTPUT, output)
            if (calls.length() > 0) it.put("tool_calls", calls)
        }
}
