/*
 * Copyright © 2026 蛮吉 (Mangi-11). Adapted from Eta v4.0.0.
 * Modified for Omalauncher Personal on 2026-12-03.
 * SPDX-License-Identifier: GPL-3.0-only
 * Upstream ProviderSseReader.readProviderSse and OpenAiChatCompletionsProvider's
 * readStreamingAssistantMessage / StreamingToolCall supply the SSE dispatch,
 * indexed argument assembly and assistant-message serialization. Omalauncher
 * adds byte/call limits and requires an intact tool-call turn before dispatch.
 * Source paths and original license are listed in THIRD_PARTY.md.
 */
package dev.omalauncher.eta

import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal const val ETA_MAX_CALLS = 128

internal class EtaResponseFailure(val issue: EtaDiagnosticsIssue, message: String) : IOException(message)

internal fun checkResponseSize(ok: Boolean) {
    if (!ok) throw EtaResponseFailure(EtaDiagnosticsIssue.OutputLimit, "Provider response exceeded its size limit")
}

internal fun emptyChatReply(reason: String?, refused: Boolean): EtaResponseFailure {
    val issue = when {
        refused || reason in setOf("refusal", "content_filter") -> EtaDiagnosticsIssue.ProviderRejected
        reason in setOf("length", "max_tokens", "max_output_tokens") -> EtaDiagnosticsIssue.OutputLimit
        reason == null || reason in setOf("stop", "end_turn", "completed") -> EtaDiagnosticsIssue.EmptyReply
        else -> EtaDiagnosticsIssue.Protocol
    }
    return EtaResponseFailure(issue, "Provider returned an empty answer")
}

private const val EVENT_LIMIT = 1_048_576

private class LimitedStream(stream: InputStream, private val limit: Int) : FilterInputStream(stream) {
    private var bytes = 0
    var bufferedOnly = false

    private fun count(n: Int) {
        bytes += n
        checkResponseSize(bytes <= limit)
    }

    override fun read(): Int {
        if (bufferedOnly && available() == 0) return -1
        return super.read().also { if (it >= 0) count(1) }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = if (bufferedOnly) minOf(available(), length) else length
        if (n == 0 && length > 0) return -1
        return super.read(buffer, offset, n).also { if (it > 0) count(it) }
    }
}

internal inline fun <T : Closeable, R> T.useProviderInput(read: (T) -> R): R = try {
    read(this)
} finally {
    try {
        close()
    } catch (_: IOException) {
    }
}

internal suspend fun readProviderSse(
    stream: InputStream, refused: () -> Boolean, limit: Int = EVENT_LIMIT, usageOnly: () -> Boolean = { false },
    onEvent: suspend (String, Boolean) -> Boolean,
) {
    val dataLines = mutableListOf<String>()
    var eventSize = 0

    suspend fun dispatch(atEof: Boolean = false): Boolean {
        val payload = when (dataLines.size) {
            0 -> return true
            1 -> dataLines[0]
            else -> dataLines.joinToString("\n")
        }
        dataLines.clear()
        eventSize = 0
        if (payload.isBlank()) return true
        currentCoroutineContext().ensureActive()
        return onEvent(payload, atEof)
    }

    val limited = LimitedStream(stream, limit)
    limited.bufferedReader(Charsets.UTF_8).useProviderInput { reader ->
        var firstLine = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val raw = try {
                reader.readLine()
            } catch (failure: IOException) {
                if (limited.bufferedOnly) break
                currentCoroutineContext().ensureActive()
                if (refused()) throw EtaResponseFailure(EtaDiagnosticsIssue.ProviderRejected, "Incomplete provider refusal")
                throw failure
            }
            if (raw == null) {
                dispatch(atEof = true)
                break
            }
            val line = if (firstLine) raw.removePrefix("\uFEFF") else raw
            firstLine = false
            when {
                line.isEmpty() -> {
                    if (!dispatch()) break
                    if (!limited.bufferedOnly && usageOnly()) {
                        limited.bufferedOnly = true
                        val ready = try { reader.ready() } catch (_: IOException) { break }
                        if (!ready) delay(100)
                    }
                }
                line.startsWith("data:") -> {
                    eventSize += line.length
                    checkResponseSize(eventSize <= EVENT_LIMIT)
                    dataLines += line.substring(if (line.getOrNull(5) == ' ') 6 else 5)
                }
            }
        }
    }
}

private class StreamingToolCall {
    var id: String? = null
    var extraContent: JSONObject? = null
    val name = StringBuilder()
    val arguments = StringBuilder()

    fun toJson(): JSONObject {
        val functionName = name.toString()
        require(!id.isNullOrBlank() && id!!.length <= 256 && functionName.matches(Regex("[a-zA-Z0-9_-]{1,64}"))) {
            "Provider returned an incomplete tool call"
        }
        return JSONObject().put("id", id).put("type", "function")
            .put("function", JSONObject().put("name", functionName).put("arguments", arguments.toString()))
            .also { if (extraContent != null) it.put("extra_content", extraContent) }
    }
}

internal suspend fun readEtaTurn(stream: InputStream, expectUsage: Boolean = false, onText: suspend (String) -> Unit): JSONObject {
    val content = StringBuilder()
    val refusalText = StringBuilder()
    val toolCalls = sortedMapOf<Int, StreamingToolCall>()
    val reasoning = StringBuilder()
    var reasoningKey = "reasoning"
    val reasoningDetails = JSONArray()
    var tokens: Long? = null
    var breakdown: EtaTokenBreakdown? = null
    fun accountTokens(chunk: JSONObject) {
        chunk.reportedTokens()?.let {
            tokens = it
            breakdown = chunk.tokenBreakdown()
        }
    }
    var sawDone = false
    var refused = false
    var finishReason: String? = null
    var payloadBytes = 0
    fun account(fragment: String) {
        payloadBytes += fragment.encodeToByteArray().size
        checkResponseSize(payloadBytes <= EVENT_LIMIT)
    }
    fun needsMore() = finishReason == null || expectUsage && tokens == null
    readProviderSse(stream, refused = { refused }, limit = 16 * EVENT_LIMIT, usageOnly = { finishReason != null }) { data, atEof ->
        val payload = data.trim()
        if (payload == "[DONE]") {
            sawDone = true
            return@readProviderSse false
        }
        val chunk = try {
            if (finishReason == null) etaProviderObject(payload) else JSONObject(payload)
        } catch (failure: JSONException) {
            if (finishReason != null || atEof && payload.startsWith('{')) return@readProviderSse false
            throw failure
        }
        if (finishReason != null) {
            if (chunk.optJSONArray("choices")?.length() == 0) accountTokens(chunk)
            return@readProviderSse false
        }
        if (!chunk.isNull("error")) throw EtaResponseFailure(EtaDiagnosticsIssue.TurnFailed, "Provider reported a streaming error")
        accountTokens(chunk)
        val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: return@readProviderSse true
        val delta = choice.optJSONObject("delta")
        if (!choice.isNull("error") || delta?.isNull("error") == false) {
            throw EtaResponseFailure(EtaDiagnosticsIssue.TurnFailed, "Provider reported a streaming error")
        }
        if (!choice.isNull("finish_reason")) finishReason = choice.getString("finish_reason")
        if (finishReason == "error" || finishReason == "content_filter") {
            throw EtaResponseFailure(EtaDiagnosticsIssue.ProviderRejected, "The provider stopped this response")
        }
        if (delta == null) return@readProviderSse needsMore()
        require(delta.isNull("role") || delta.optString("role") == "assistant") { "Invalid provider message role" }
        if (!delta.isNull("refusal")) {
            refused = true
            (delta.opt("refusal") as? String)?.takeIf(String::isNotEmpty)?.let {
                account(it)
                refusalText.append(it)
                checkResponseSize(refusalText.length <= 64 * 1024)
                etaProviderProgress()
            }
        }
        (delta.opt("content") as? String)?.takeIf(String::isNotEmpty)?.let {
            account(it)
            content.append(it)
            checkResponseSize(content.length <= 64 * 1024)
            onText(it)
        }
        val priorReasoningLength = reasoning.length
        (delta.opt("reasoning_content") as? String)?.let {
            reasoningKey = "reasoning_content"
            account(it)
            reasoning.append(it)
        } ?: (delta.opt("reasoning") as? String)?.let { account(it); reasoning.append(it) }
        val details = delta.optJSONArray("reasoning_details")
        if (details != null) {
            account(details.toString())
            for (i in 0 until details.length()) reasoningDetails.put(details.getJSONObject(i))
        }
        if (reasoning.length > priorReasoningLength || details != null && details.length() > 0) etaProviderProgress()
        val deltaToolCalls = delta.optJSONArray("tool_calls") ?: return@readProviderSse needsMore()
        for (i in 0 until deltaToolCalls.length()) {
            val item = deltaToolCalls.getJSONObject(i)
            val index = item.optInt("index", i)
            require(index in 0 until ETA_MAX_CALLS) { "Provider returned too many tool calls" }
            val call = toolCalls.getOrPut(index) { StreamingToolCall() }
            if (!item.isNull("id")) {
                val id = item.getString("id")
                require(id.isNotBlank() && id.length <= 256) { "Invalid provider tool call ID" }
                require(call.id == null || call.id == id) { "Provider changed a tool call ID" }
                call.id = id
            }
            require(item.isNull("type") || item.getString("type") == "function") { "Unsupported Provider tool type" }
            item.optJSONObject("extra_content")?.let { account(it.toString()); call.extraContent = it }
            val function = item.optJSONObject("function")
            (function?.opt("name") as? String)?.let(call.name::append)
            (function?.opt("arguments") as? String)?.let {
                account(it)
                call.arguments.append(it)
                if (it.isNotEmpty()) etaProviderProgress()
            }
            checkResponseSize(call.name.length <= 64 && call.arguments.length <= 96 * 1024)
        }
        needsMore()
    }
    if (!sawDone && finishReason == null) {
        if (refused) throw EtaResponseFailure(EtaDiagnosticsIssue.ProviderRejected, "Incomplete provider refusal")
        throw java.io.EOFException("Provider stream ended before completion")
    }
    require(finishReason != "tool_calls" || toolCalls.isNotEmpty()) { "Provider returned an incomplete tool-call batch" }
    if (content.isBlank() && refusalText.isNotBlank()) {
        checkResponseSize(content.length + refusalText.length <= 64 * 1024)
        content.append(refusalText)
        onText(refusalText.toString())
    }
    if (toolCalls.isEmpty() && content.isBlank()) {
        throw emptyChatReply(finishReason, refused)
    }
    return JSONObject().put("role", "assistant").put("content", content.toString())
        .put("finish_reason", finishReason ?: if (toolCalls.isEmpty()) "stop" else "unknown").also { message ->
        message.putOpt(ETA_TOKENS, tokens)
        message.putOpt(ETA_USAGE, breakdown?.encode())
        if (refused) message.put("refusal", true)
        if (toolCalls.isNotEmpty()) {
            message.put("tool_calls", JSONArray().also { array -> toolCalls.values.forEach { array.put(it.toJson()) } })
            if (reasoningDetails.length() > 0) message.put("reasoning_details", reasoningDetails)
            if (reasoning.isNotEmpty()) message.put(reasoningKey, reasoning.toString())
        }
    }
}
