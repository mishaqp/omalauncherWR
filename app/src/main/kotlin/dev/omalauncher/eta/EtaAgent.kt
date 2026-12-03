/*
 * Copyright © 2026 蛮吉 (Mangi-11). Request construction adapted from
 * OpenAiChatCompletionsProvider in Eta v4.0.0, modified on 2026-12-03.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.AgentLoop
import dev.omalauncher.eta.vendor.AgentModelRetry
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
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
import org.json.JSONObject

internal class EtaHttpException(val status: Int) : IOException("Provider returned HTTP $status")

internal fun interface EtaProvider {
    suspend fun complete(
        config: EtaConfig,
        messages: JSONArray,
        tools: JSONArray,
        onText: suspend (String) -> Unit,
    ): JSONObject

    suspend fun completeWithSummary(
        config: EtaConfig,
        messages: JSONArray,
        tools: JSONArray,
        onText: suspend (String) -> Unit,
        onSummary: suspend (String) -> Unit,
    ): JSONObject = complete(config, messages, tools, onText)

}

internal class EtaAgent(
    private val tools: EtaTools,
    private val codex: EtaProvider = EtaCodexProvider(),
    private val connection: (() -> HttpURLConnection)? = null,
) {
    suspend fun run(
        config: EtaConfig,
        history: List<EtaMessage>,
        prompt: String,
        onEvent: suspend (EtaEvent) -> Unit,
    ): String = run(config, history, prompt, "", {}, onEvent)

    suspend fun run(
        config: EtaConfig,
        history: List<EtaMessage>,
        prompt: String,
        systemContext: String,
        onTranscript: suspend (List<EtaMessage>) -> Unit,
        onEvent: suspend (EtaEvent) -> Unit,
    ): String = run(config, history, prompt, systemContext, emptyList(), onTranscript, onEvent)

    suspend fun run(
        config: EtaConfig,
        history: List<EtaMessage>,
        prompt: String,
        systemContext: String,
        attachments: List<EtaAttachment> = emptyList(),
        onTranscript: suspend (List<EtaMessage>) -> Unit,
        onEvent: suspend (EtaEvent) -> Unit,
    ): String {
        if (config.provider == EtaProviderId.CODEX) {
            require(config.codex != null) { "Sign in to Codex" }
        } else {
            require(config.apiKey.isNotBlank() && config.apiKey.none(Char::isISOControl)) { "Enter a valid provider API key" }
        }
        require(config.model.isNotBlank() && config.model.length <= 256) { "Enter a model ID" }
        require((prompt.isNotBlank() || attachments.isNotEmpty()) && prompt.length <= 64 * 1024) { "Message is empty or too long" }

        val messages = JSONArray().put(message("system", ETA_AGENT_PROMPT))
        if (systemContext.isNotBlank()) messages.put(message("system", systemContext.take(16 * 1024)))
        AgentConversationCodec.restore(history, config.provider).forEach(messages::put)
        val user = if (attachments.isEmpty()) message("user", prompt) else withContext(Dispatchers.Default) {
            etaAttachmentMessage(prompt, attachments, config.provider)
        }
        messages.put(user)

        val provider = if (config.provider == EtaProviderId.CODEX) codex else EtaProvider(::chatCompletions)
        val retry = AgentModelRetry()
        return AgentLoop(messages, tools, config.provider, { round, conversation, definitions ->
            var firstText = true
            var summaryLength = 0
            withTimeoutOrNull(180_000L) {
                retry.complete(request = { stream ->
                    provider.completeWithSummary(config, conversation, definitions, stream) { delta ->
                        if (delta.isNotEmpty() && summaryLength < 4096) {
                            val visible = delta.etaTextPrefix(4096 - summaryLength)
                            if (visible.isNotEmpty()) {
                                summaryLength += visible.length
                                onEvent(EtaEvent.Summary(visible))
                            }
                        }
                    }
                }, onText = { delta ->
                    if (delta.isNotEmpty()) {
                        if (firstText) {
                            firstText = false
                            onEvent(EtaEvent.Progress(round, EtaPhase.FirstText))
                        }
                        onEvent(EtaEvent.Text(delta))
                    }
                }, hasVisibleSummary = { summaryLength > 0 })
            } ?: throw IOException("Model response timed out")
        }, onTranscript, onEvent).run()
    }

    private suspend fun chatCompletions(
        config: EtaConfig,
        messages: JSONArray,
        tools: JSONArray,
        onText: suspend (String) -> Unit,
    ): JSONObject {
        val history = JSONArray()
        for (index in 0 until messages.length()) {
            history.put(etaChatHistoryMessage(messages.getJSONObject(index), config.provider))
        }
        val request = JSONObject().put("model", config.model).put("stream", true).put("messages", history)
        if (tools.length() > 0) request.put("tools", tools).put("tool_choice", "auto")
        return fetch(config, request, onText)
    }

    private suspend fun fetch(config: EtaConfig, request: JSONObject, onText: suspend (String) -> Unit): JSONObject = coroutineScope {
        val caller = currentCoroutineContext().minusKey(Job)
        val http = connection?.invoke() ?: (URL(requireNotNull(config.provider.completionsUrl)).openConnection() as HttpURLConnection)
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
                http.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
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


private val chatPrivate = setOf(ETA_CODEX_OUTPUT)
private val deepSeekPrivate = chatPrivate + setOf("reasoning", "reasoning_details")
private val openAiPrivate = deepSeekPrivate + "reasoning_content"

internal fun etaChatHistoryMessage(stored: JSONObject, provider: EtaProviderId): JSONObject {
    if (stored.getString("role") != "assistant") return stored
    val privateKeys = when (provider) {
        EtaProviderId.DEEPSEEK -> deepSeekPrivate
        EtaProviderId.OPENAI -> openAiPrivate
        else -> chatPrivate
    }
    if (privateKeys.none(stored::has)) return stored
    val projected = JSONObject()
    stored.keys().forEach { key -> if (key !in privateKeys) projected.put(key, stored.get(key)) }
    if (provider == EtaProviderId.DEEPSEEK && stored.has("reasoning") && !stored.has("reasoning_content")) {
        projected.put("reasoning_content", stored.get("reasoning"))
    }
    return projected
}
