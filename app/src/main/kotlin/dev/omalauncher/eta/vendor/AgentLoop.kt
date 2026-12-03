/*
 * Copyright © 2026 蛮吉 (Mangi-11). Modified for Omalauncher Personal on 2026-12-03.
 * Excerpted and adapted from Eta v4.0.0 agent/model/AgentLoop.kt:
 * run, appendMessage, publishTranscript, executeToolBatch, executeTool, rejectedToolOutcome.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package dev.omalauncher.eta.vendor

import dev.omalauncher.eta.EtaEvent
import dev.omalauncher.eta.EtaPhase
import dev.omalauncher.eta.EtaMessage
import dev.omalauncher.eta.EtaProviderId
import dev.omalauncher.eta.EtaToolResult
import dev.omalauncher.eta.EtaTools
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal class EtaRunLimitException : IOException("The work limit for this request was reached")

private const val MAX_PROVIDER_ROUNDS = 16
private const val MAX_REQUESTED_CALLS = 24

internal class AgentLoop(
    private val messages: JSONArray,
    private val tools: EtaTools,
    private val providerId: EtaProviderId,
    private val provider: suspend (Int, JSONArray, JSONArray) -> JSONObject,
    private val onTranscript: suspend (List<EtaMessage>) -> Unit,
    private val onEvent: suspend (EtaEvent) -> Unit,
) {
    private val transcript = mutableListOf<EtaMessage>()
    private val seenIds = mutableSetOf<String>()
    private val availableToolNames = tools.specs.mapTo(mutableSetOf()) { it.name }
    private val definitions = JSONArray().also { array ->
        tools.specs.forEach { spec ->
            array.put(JSONObject().put("type", "function").put("function",
                JSONObject().put("name", spec.name).put("description", spec.description).put("parameters", spec.parameters)))
        }
    }

    private suspend fun appendMessages(batch: List<JSONObject>) {
        for (message in batch) {
            messages.put(message)
            transcript += AgentConversationCodec.transcriptMessage(message, providerId)
        }
        onTranscript(transcript.toList())
    }

    suspend fun run(): String {
        for (i in 0 until messages.length()) {
            AgentConversationCodec.parseToolCalls(messages.getJSONObject(i)).forEach { seenIds += it.id }
        }
        var requested = 0
        var round = 1
        while (true) {
            currentCoroutineContext().ensureActive()
            onEvent(EtaEvent.Progress(round, EtaPhase.Requesting))
            val assistantMessage = provider(round, messages, definitions)
            currentCoroutineContext().ensureActive()
            val stopReason = assistantMessage.optString("finish_reason")
            if (stopReason in setOf("content_filter", "error", "refusal")) throw IOException("The provider stopped this response")
            val toolCalls = AgentConversationCodec.parseToolCalls(assistantMessage)
            if (toolCalls.isNotEmpty()) {
                toolCalls.forEach { check(seenIds.add(it.id)) { "Provider repeated a tool call ID" } }
                val request = AgentConversationCodec.assistantHistoryMessage(assistantMessage, toolCalls)
                if (round == MAX_PROVIDER_ROUNDS || requested + toolCalls.size > MAX_REQUESTED_CALLS) {
                    val refusal = JSONObject().put("ok", false).put("code", "RUN_LIMIT")
                        .put("result", "This entire batch was skipped at the work limit. None of its calls ran.").toString()
                    appendMessages(listOf(request) + toolCalls.map { AgentConversationCodec.toolResultMessage(it.id, refusal) })
                    throw EtaRunLimitException()
                }
                requested += toolCalls.size
                appendMessages(listOf(request))
                onEvent(EtaEvent.Progress(round, EtaPhase.Tools, toolCalls.size))
                executeToolBatch(toolCalls, stopReason)
                round += 1
                continue
            }
            val content = (assistantMessage.opt("content") as? String).orEmpty()
            require(stopReason in setOf("stop", "end_turn", "completed") && content.isNotBlank()) { "Provider returned an incomplete answer" }
            appendMessages(listOf(AgentConversationCodec.assistantHistoryMessage(assistantMessage, emptyList())))
            onEvent(EtaEvent.Progress(round, EtaPhase.Finished))
            return content
        }
    }

    private suspend fun executeToolBatch(calls: List<ToolCall>, stopReason: String) {
        for (call in calls) {
            currentCoroutineContext().ensureActive()
            val outcome = when {
                stopReason in setOf("length", "max_tokens", "max_output_tokens") -> rejectedToolOutcome(
                    "TRUNCATED_TOOL_CALL", "Tool arguments were truncated. Submit a complete call to continue.")
                stopReason !in setOf("tool_calls", "tool_use") -> rejectedToolOutcome(
                    "UNEXPECTED_TOOL_CALL", "The provider did not finish in a tool-use state.")
                call.name !in availableToolNames -> rejectedToolOutcome("TOOL_NOT_AVAILABLE", "Unknown tool")
                else -> null
            }
            onEvent(EtaEvent.ToolStarted(call.name))
            val (result, code) = outcome ?: executeTool(call)
            currentCoroutineContext().ensureActive()
            val body = JSONObject().put("ok", !result.isError).put("result", jsonValue(result.text) ?: result.text)
            if (code != null) body.put("code", code)
            appendMessages(listOf(AgentConversationCodec.toolResultMessage(call.id, body.toString())))
            onEvent(EtaEvent.ToolFinished(call.name, result))
        }
    }

    private suspend fun executeTool(call: ToolCall): Pair<EtaToolResult, String?> {
        val arguments = jsonValue(call.argumentsJson) as? JSONObject
            ?: return rejectedToolOutcome("INVALID_ARGUMENTS", "Tool arguments must be a JSON object")
        val result = try {
            currentCoroutineContext().ensureActive()
            tools.execute(call.name, arguments)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return rejectedToolOutcome("TOOL_ERROR", "The tool could not complete the request")
        }
        val bounded = if (result.text.length <= 64 * 1024) result else result.copy(text = result.text.take(64 * 1024) + "\n[output truncated]")
        return bounded to null
    }

    private fun rejectedToolOutcome(code: String, message: String): Pair<EtaToolResult, String> =
        EtaToolResult(message, isError = true) to code

    private fun jsonValue(text: String): Any? {
        if (text.trimStart().firstOrNull() !in listOf('{', '[')) return null
        return try {
            val parser = JSONTokener(text)
            parser.nextValue().takeIf { parser.nextClean() == '\u0000' }
        } catch (_: JSONException) {
            null
        }
    }
}
