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

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_MAX_CALLS = 128

private class LimitedStream(stream: InputStream) : FilterInputStream(stream) {
    private var bytes = 0

    private fun count(n: Int) {
        bytes += n
        if (bytes > 1_048_576) throw IOException("Provider response exceeded 1 MiB")
    }

    override fun read(): Int = super.read().also { if (it >= 0) count(1) }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        super.read(buffer, offset, length).also { if (it > 0) count(it) }
}

internal suspend fun readProviderSse(stream: InputStream, onEvent: suspend (String) -> Boolean) {
    val dataLines = mutableListOf<String>()

    suspend fun dispatch(): Boolean {
        val payload = when (dataLines.size) {
            0 -> return true
            1 -> dataLines[0]
            else -> dataLines.joinToString("\n")
        }
        dataLines.clear()
        if (payload.isBlank()) return true
        currentCoroutineContext().ensureActive()
        return onEvent(payload)
    }

    LimitedStream(stream).bufferedReader(Charsets.UTF_8).use { reader ->
        var firstLine = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val raw = reader.readLine()
            if (raw == null) {
                dispatch()
                break
            }
            val line = if (firstLine) raw.removePrefix("\uFEFF") else raw
            firstLine = false
            when {
                line.isEmpty() -> if (!dispatch()) break
                line.startsWith("data:") -> dataLines += line.substring(if (line.getOrNull(5) == ' ') 6 else 5)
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

internal suspend fun readEtaTurn(stream: InputStream, onText: suspend (String) -> Unit): JSONObject {
    val content = StringBuilder()
    val refusalText = StringBuilder()
    val toolCalls = sortedMapOf<Int, StreamingToolCall>()
    val reasoning = StringBuilder()
    var reasoningKey = "reasoning"
    val reasoningDetails = JSONArray()
    var sawDone = false
    var refused = false
    var finishReason: String? = null
    readProviderSse(stream) { data ->
        val payload = data.trim()
        if (payload == "[DONE]") {
            sawDone = true
            return@readProviderSse false
        }
        val chunk = JSONObject(payload)
        if (!chunk.isNull("error")) throw IOException("Provider reported a streaming error")
        val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: return@readProviderSse true
        if (!choice.isNull("finish_reason")) finishReason = choice.getString("finish_reason")
        if (finishReason == "error" || finishReason == "content_filter") {
            throw IOException("The provider stopped this response")
        }
        val delta = choice.optJSONObject("delta") ?: return@readProviderSse finishReason == null
        if (!delta.isNull("refusal")) {
            refused = true
            (delta.opt("refusal") as? String)?.takeIf(String::isNotEmpty)?.let {
                refusalText.append(it)
                require(refusalText.length <= 64 * 1024) { "Provider refusal exceeded 64 KiB" }
                etaProviderProgress()
            }
        }
        (delta.opt("content") as? String)?.takeIf(String::isNotEmpty)?.let {
            content.append(it)
            require(content.length <= 64 * 1024) { "Provider text exceeded 64 KiB" }
            onText(it)
        }
        val priorReasoningLength = reasoning.length
        (delta.opt("reasoning_content") as? String)?.let {
            reasoningKey = "reasoning_content"
            reasoning.append(it)
        } ?: (delta.opt("reasoning") as? String)?.let(reasoning::append)
        val details = delta.optJSONArray("reasoning_details")
        if (details != null) {
            for (i in 0 until details.length()) reasoningDetails.put(details.getJSONObject(i))
        }
        if (reasoning.length > priorReasoningLength || details != null && details.length() > 0) etaProviderProgress()
        val deltaToolCalls = delta.optJSONArray("tool_calls") ?: return@readProviderSse finishReason == null
        for (i in 0 until deltaToolCalls.length()) {
            val item = deltaToolCalls.getJSONObject(i)
            val index = item.optInt("index", i)
            require(index in 0 until ETA_MAX_CALLS) { "Provider returned too many tool calls" }
            val call = toolCalls.getOrPut(index) { StreamingToolCall() }
            if (!item.isNull("id")) {
                val id = item.getString("id")
                require(call.id == null || call.id == id) { "Provider changed a tool call ID" }
                call.id = id
            }
            require(item.isNull("type") || item.getString("type") == "function") { "Unsupported Provider tool type" }
            item.optJSONObject("extra_content")?.let { call.extraContent = it }
            val function = item.optJSONObject("function")
            (function?.opt("name") as? String)?.let(call.name::append)
            (function?.opt("arguments") as? String)?.let {
                call.arguments.append(it)
                if (it.isNotEmpty()) etaProviderProgress()
            }
            require(call.name.length <= 64 && call.arguments.length <= 96 * 1024) { "Provider tool call exceeded its size limit" }
        }
        finishReason == null
    }
    require(sawDone || finishReason != null) { "Provider stream ended before completion" }
    require(finishReason != "tool_calls" || toolCalls.isNotEmpty()) { "Provider returned an incomplete tool-call batch" }
    if (content.isBlank() && refusalText.isNotBlank()) {
        require(content.length + refusalText.length <= 64 * 1024) { "Provider text exceeded 64 KiB" }
        content.append(refusalText)
        onText(refusalText.toString())
    }
    require(toolCalls.isNotEmpty() || content.isNotBlank()) { "Provider returned an empty answer" }
    return JSONObject().put("role", "assistant").put("content", content.toString())
        .put("finish_reason", finishReason ?: if (toolCalls.isEmpty()) "stop" else "unknown").also { message ->
        if (refused) message.put("refusal", true)
        if (toolCalls.isNotEmpty()) {
            message.put("tool_calls", JSONArray().also { array -> toolCalls.values.forEach { array.put(it.toJson()) } })
            if (reasoningDetails.length() > 0) message.put("reasoning_details", reasoningDetails)
            if (reasoning.isNotEmpty()) message.put(reasoningKey, reasoning.toString())
        }
    }
}
