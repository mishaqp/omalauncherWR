/*
 * Copyright © 2026 蛮吉 (Mangi-11). Adapted for Omalauncher Personal on 2026-12-03
 * from Eta v4.0.0 AgentConversationCodec.kt and AgentToolBatchRecovery.kt.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package dev.omalauncher.eta.vendor

import dev.omalauncher.eta.ETA_MAX_CALLS
import dev.omalauncher.eta.EtaMessage
import dev.omalauncher.eta.EtaProviderId
import dev.omalauncher.eta.matchesProvider
import dev.omalauncher.eta.maySendHistoryTo
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class ToolCall(val id: String, val name: String, val argumentsJson: String, val raw: JSONObject)

internal object AgentConversationCodec {
    fun assistantHistoryMessage(source: JSONObject, toolCalls: List<ToolCall>): JSONObject =
        JSONObject()
            .put("role", "assistant")
            .put("content", source.opt("content") ?: JSONObject.NULL)
            .also { message ->
                if (toolCalls.isNotEmpty()) {
                    message.put("tool_calls", JSONArray().also { calls -> toolCalls.forEach { calls.put(it.raw) } })
                }
                for (key in listOf("reasoning_content", "reasoning", "reasoning_details", "_eta_codex_output")) {
                    if (!source.isNull(key)) message.put(key, source.get(key))
                }
            }

    fun toolResultMessage(toolCallId: String, content: String): JSONObject = JSONObject()
        .put("role", "tool")
        .put("tool_call_id", toolCallId)
        .put("content", content)

    fun parseToolCalls(message: JSONObject): List<ToolCall> {
        val rawCalls = message.optJSONArray("tool_calls") ?: return emptyList()
        require(rawCalls.length() <= ETA_MAX_CALLS) { "Too many tool calls" }
        return buildList {
            for (index in 0 until rawCalls.length()) {
                val raw = rawCalls.getJSONObject(index)
                val function = raw.getJSONObject("function")
                val id = raw.getString("id")
                val name = function.getString("name")
                require(id.isNotBlank() && id.length <= 256 && name.matches(TOOL_NAME)) { "Invalid provider tool call" }
                val arguments = when (val value = function.opt("arguments")) {
                    is JSONObject -> value.toString()
                    is String -> value
                    else -> ""
                }
                require(arguments.length <= 96 * 1024) { "Tool arguments exceeded their size limit" }
                add(ToolCall(id, name, arguments, raw))
            }
        }
    }

    fun transcriptMessage(message: JSONObject, provider: EtaProviderId): EtaMessage {
        val text = (message.opt("content") as? String).orEmpty()
        return EtaMessage(message.getString("role"), text, message.toString(), provider)
    }

    fun restore(history: List<EtaMessage>, provider: EtaProviderId, profileKey: String? = null): List<JSONObject> {
        if (!history.maySendHistoryTo(profileKey)) return emptyList()
        var remaining = 128 * 1024
        val compact = history.sumOf { it.providerMessage?.length ?: it.text.length } > remaining
        val retained = mutableListOf<JSONObject>()
        val latestUser = history.indexOfLast { it.role == "user" }
        val request = history.indexOfLast { it.role == "user" && !it.liveClarification && !it.recoveryContinuation }
        val clarification = history.indexOfLast { it.role == "user" && it.liveClarification }
        for (index in history.indices.reversed()) {
            val row = if (compact) history[index].forProviderWindow() else history[index]
            val pinned = index == request || index == latestUser || index == clarification && index > request
            val insideBatch = retained.lastOrNull()?.optString("role") == "tool" && retained.size < ETA_MAX_CALLS + 48
            if (!pinned && (remaining < 0 || retained.size >= 48 && !insideBatch)) {
                if (index < request || latestUser == -1) break
                continue
            }
            if (row.role !in setOf("user", "assistant", "tool")) continue
            val foreign = !row.matchesProvider(provider, profileKey)
            if (foreign && (row.role == "tool" || (row.role == "assistant" && row.text.isBlank()))) continue
            val wire = if (foreign) null else row.providerMessage
            remaining -= wire?.length ?: row.text.length
            if (remaining < 0 && !pinned) continue
            val raw = if (wire == null) null else try { JSONObject(wire) } catch (_: JSONException) { null }
            val message = when {
                row.role == "user" -> {
                    val content = if (row.attachmentNames.isEmpty()) row.text else buildString {
                        if (row.text.isNotBlank()) append(row.text).append('\n').append('\n')
                        append("[Previously attached files (names only; contents are not part of this turn): ")
                        append(row.attachmentNames.joinToString(", "))
                        append(']')
                    }
                    JSONObject().put("role", "user").put("content", content)
                }
                row.role == "assistant" && raw?.optString("role") == "assistant" -> assistantHistoryMessage(raw, parseToolCalls(raw))
                row.role == "assistant" -> JSONObject().put("role", "assistant").put("content", row.text)
                raw?.optString("role") == "tool" -> toolResultMessage(raw.optString("tool_call_id"), row.text)
                else -> continue
            }
            retained += message
        }
        return completeInterrupted(retained.asReversed())
    }

    private fun completeInterrupted(messages: List<JSONObject>): List<JSONObject> {
        val open = linkedSetOf<String>()
        val recovered = mutableListOf<JSONObject>()
        fun closeBatch() {
            open.forEach { id ->
                val result = JSONObject().put("ok", false).put("code", "TOOL_INTERRUPTED")
                    .put("message", "The operation's outcome is unknown. Check the current state before retrying.")
                recovered += toolResultMessage(id, result.toString())
            }
            open.clear()
        }
        messages.forEach { message ->
            if (message.getString("role") == "tool") {
                if (open.remove(message.getString("tool_call_id"))) recovered += message
            } else {
                closeBatch()
                recovered += message
                parseToolCalls(message).forEach { open += it.id }
            }
        }
        closeBatch()
        return recovered
    }

    private val TOOL_NAME = Regex("[a-zA-Z0-9_-]{1,64}")
}
