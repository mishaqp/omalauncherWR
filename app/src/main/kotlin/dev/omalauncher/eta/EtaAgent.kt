/*
 * Copyright © 2026 蛮吉 (Mangi-11). OpenRouter request construction
 * adapted from OpenAiChatCompletionsProvider in Eta v4.0.0.
 * Modified for Omalauncher Personal on 2026-12-03.
 * SPDX-License-Identifier: GPL-3.0-only
 * The bounded coroutine loop, Omalauncher tool adapter and HTTP transport
 * are local adaptations. See THIRD_PARTY.md for the tagged sources.
 */
package dev.omalauncher.eta

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

private const val OPENROUTER_CHAT = "https://openrouter.ai/api/v1/chat/completions"
private const val MAX_ROUNDS = 8

internal class EtaHttpException(val status: Int) : IOException("OpenRouter returned HTTP $status")

internal class EtaAgent(
    private val tools: EtaTools,
    private val connection: () -> HttpURLConnection = { URL(OPENROUTER_CHAT).openConnection() as HttpURLConnection },
) {
    suspend fun run(
        config: EtaConfig,
        history: List<EtaMessage>,
        prompt: String,
        onEvent: suspend (EtaEvent) -> Unit,
    ): String {
        require(config.apiKey.isNotBlank() && config.apiKey.none(Char::isISOControl)) { "Enter a valid OpenRouter API key" }
        require(config.model.isNotBlank() && config.model.length <= 256) { "Enter an OpenRouter model ID" }
        require(prompt.isNotBlank() && prompt.length <= 64 * 1024) { "Message is empty or too long" }

        val messages = JSONArray().put(message("system", ETA_AGENT_PROMPT))
        val recent = history.takeLast(48).filter { it.role == "user" || it.role == "assistant" }
        var remaining = 128 * 1024
        var first = recent.size
        while (first > 0 && recent[first - 1].text.length <= remaining) {
            remaining -= recent[--first].text.length
        }
        for (i in first until recent.size) messages.put(message(recent[i].role, recent[i].text))
        messages.put(message("user", prompt))

        val specs = tools.specs.associateBy { it.name }
        val definitions = JSONArray()
        specs.values.forEach {
            definitions.put(JSONObject().put("type", "function").put("function",
                JSONObject().put("name", it.name).put("description", it.description).put("parameters", it.parameters)))
        }
        val seen = mutableSetOf<String>()
        repeat(MAX_ROUNDS) { round ->
            currentCoroutineContext().ensureActive()
            val request = JSONObject().put("model", config.model).put("stream", true).put("messages", messages)
            if (definitions.length() > 0) request.put("tools", definitions).put("tool_choice", "auto")
            val assistant = withTimeoutOrNull(180_000L) {
                fetch(config.apiKey, request) { onEvent(EtaEvent.Text(it)) }
            } ?: throw IOException("OpenRouter response timed out")
            val calls = assistant.optJSONArray("tool_calls") ?: return assistant.getString("content")
            check(round + 1 < MAX_ROUNDS && seen.size + calls.length() <= ETA_MAX_CALLS) { "Tool-use limit reached" }
            for (i in 0 until calls.length()) {
                check(seen.add(calls.getJSONObject(i).getString("id"))) { "OpenRouter repeated a tool call ID" }
            }
            messages.put(assistant)
            for (i in 0 until calls.length()) {
                currentCoroutineContext().ensureActive()
                val call = calls.getJSONObject(i)
                val function = call.getJSONObject("function")
                val name = function.getString("name")
                onEvent(EtaEvent.ToolStarted(name))
                val result = execute(name, function.getString("arguments"), name in specs)
                currentCoroutineContext().ensureActive()
                val bounded = if (result.text.length <= 64 * 1024) result else result.copy(text = result.text.take(64 * 1024) + "\n[output truncated]")
                onEvent(EtaEvent.ToolFinished(name, bounded))
                val body = JSONObject().put("ok", !bounded.isError).put("result", bounded.text)
                messages.put(message("tool", body.toString()).put("tool_call_id", call.getString("id")))
            }
        }
        error("Tool-use limit reached")
    }

    private suspend fun execute(name: String, rawArguments: String, registered: Boolean): EtaToolResult {
        if (!registered) return EtaToolResult("Unknown tool", isError = true)
        val arguments = try {
            val parser = JSONTokener(rawArguments)
            (parser.nextValue() as? JSONObject)?.takeIf { parser.nextClean() == '\u0000' }
        } catch (_: JSONException) {
            null
        } ?: return EtaToolResult("Tool arguments must be a JSON object", isError = true)
        currentCoroutineContext().ensureActive()
        return try {
            tools.execute(name, arguments)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            EtaToolResult("The tool could not complete the request", isError = true)
        }
    }

    private suspend fun fetch(key: String, request: JSONObject, onText: suspend (String) -> Unit): JSONObject = coroutineScope {
        val caller = currentCoroutineContext().minusKey(Job)
        val http = connection()
        val closer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                http.disconnect()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                val body = request.toString().toByteArray(Charsets.UTF_8)
                require(body.size <= 2 * 1024 * 1024) { "Conversation exceeds the request size limit" }
                http.instanceFollowRedirects = false
                http.useCaches = false
                http.connectTimeout = 15_000
                http.readTimeout = 60_000
                http.requestMethod = "POST"
                http.doOutput = true
                http.setRequestProperty("Authorization", "Bearer $key")
                http.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                http.setRequestProperty("Accept", "text/event-stream")
                http.setFixedLengthStreamingMode(body.size)
                http.outputStream.use { it.write(body) }
                val status = http.responseCode
                if (status !in 200..299) throw EtaHttpException(status)
                readEtaTurn(http.inputStream) { delta -> withContext(caller) { onText(delta) } }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            closer.cancel()
        }
    }

    private fun message(role: String, text: String) = JSONObject().put("role", role).put("content", text)
}
