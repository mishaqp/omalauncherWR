/*
 * Copyright © 2026 蛮吉 (Mangi-11). Adapted from Eta v4.0.0.
 * https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/AuthorizedProviderHttp.kt
 * https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/data/repository/catalog/CodexModelCatalog.kt
 * SPDX-License-Identifier: GPL-3.0-only
 * Omalauncher Personal modification, 2026-12-03.
 */
package dev.omalauncher.eta

import java.io.IOException
import java.net.HttpURLConnection
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class EtaCodexModel(
    val slug: String,
    val name: String,
    val supportsSummaries: Boolean = false,
    val reasoning: EtaReasoningOptions? = null,
)

internal class EtaCodexProvider(
    private val auth: EtaCodexAuth = EtaCodexAuth(),
    private val currentSession: (suspend (EtaCodexSession) -> EtaCodexSession)? = null,
    private val onRefreshed: suspend (old: EtaCodexSession, new: EtaCodexSession) -> Unit = { _, _ -> },
) : EtaProvider {
    private companion object {
        val refreshLock = Mutex()
    }
    private var lastRefresh: Pair<EtaCodexSession, EtaCodexSession>? = null
    private val conversationId = UUID.randomUUID().toString()

    suspend fun models(session: EtaCodexSession): List<EtaCodexModel> =
        authorized(session, ETA_CODEX_MODELS, "application/json", null) {
            etaCodexModels(etaCodexReadJson(it.inputStream, 1024 * 1024))
        }

    override suspend fun complete(
        config: EtaConfig,
        messages: JSONArray,
        tools: JSONArray,
        onText: suspend (String) -> Unit,
    ): JSONObject = completeWithSummary(config, messages, tools, onText, {})

    override suspend fun completeWithSummary(
        config: EtaConfig,
        messages: JSONArray,
        tools: JSONArray,
        onText: suspend (String) -> Unit,
        onSummary: suspend (String) -> Unit,
    ): JSONObject {
        require(config.provider == EtaProviderId.CODEX)
        val session = config.codex ?: throw EtaCodexAuthException("oauth_session_missing", "Sign in to Codex")
        val request = withContext(Dispatchers.Default) {
            etaCodexRequest(config.model, messages, tools, publicSummary = config.codexSummaries, effort = config.effectiveReasoning)
                .toString().toByteArray(Charsets.UTF_8)
        }
        val caller = currentCoroutineContext().minusKey(Job)
        return authorized(session, ETA_CODEX_RESPONSES, "text/event-stream", request) {
            readEtaCodexResponse(it.inputStream,
                onSummary = { value -> withContext(caller) { onSummary(value) } },
                onText = { value -> withContext(caller) { onText(value) } },
            )
        }
    }

    private suspend fun fresh(session: EtaCodexSession, rejected: Boolean = false): EtaCodexSession = refreshLock.withLock {
        val cached = lastRefresh?.takeIf { it.first == session }?.second
        val current = currentSession?.invoke(session) ?: cached ?: session
        val valid = current.expiresAt > System.currentTimeMillis() + 60_000
        if (valid && (!rejected || current.accessToken != session.accessToken)) return@withLock current
        val next = try {
            auth.refresh(current).also { onRefreshed(current, it) }
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            if (failure is EtaCodexAuthException) throw failure
            throw EtaCodexAuthException("oauth_request_failed", "Codex session refresh could not be confirmed")
        }
        lastRefresh = session to next
        next
    }

    private suspend fun <T : Any> authorized(
        session: EtaCodexSession,
        url: String,
        accept: String,
        request: ByteArray?,
        consume: suspend (HttpURLConnection) -> T,
    ): T {
        require(url == ETA_CODEX_MODELS || url == ETA_CODEX_RESPONSES)
        var current = fresh(session)
        repeat(2) { attempt ->
            require(current.accountId.matches(Regex("[a-zA-Z0-9_-]{1,512}")))
            require(current.accessToken.length in 1..65_536 && current.accessToken.all { it.code in 33..126 })
            val headers = linkedMapOf(
                "Authorization" to "Bearer " + current.accessToken,
                "ChatGPT-Account-Id" to current.accountId,
                "originator" to "eta",
                "OpenAI-Beta" to "responses=experimental",
                "session-id" to conversationId,
            )
            val result = auth.http.request(url, accept, request, "application/json; charset=utf-8", headers) {
                when (val status = it.etaResponseCode()) {
                    401 -> null
                    in 200..299 -> consume(it)
                    else -> throw etaHttpFailure(status, it)
                }
            }
            if (result != null) return result
            if (attempt == 0) current = fresh(current, rejected = true)
        }
        throw EtaCodexAuthException("oauth_session_expired", "Sign in to Codex again")
    }
}

internal fun etaCodexModels(response: JSONObject): List<EtaCodexModel> {
    val items = response.optJSONArray("models") ?: throw IOException("Codex did not return a model catalogue")
    if (items.length() > 2000) throw IOException("Codex model catalogue exceeded its size limit")
    return (0 until items.length()).mapNotNull { index ->
        val item = items.getJSONObject(index)
        when (item.optString("visibility")) {
            "hide", "none" -> return@mapNotNull null
            "list" -> Unit
            else -> throw IOException("Invalid Codex model visibility")
        }
        val slug = item.getString("slug")
        require(slug.matches(Regex("[a-zA-Z0-9_.-]{1,200}"))) { "Invalid Codex model ID" }
        val name = item.optString("display_name", slug).ifBlank { slug }.take(200)
        val rawLevels = item.optJSONArray("supported_reasoning_levels")
        val levels = (0 until (rawLevels?.length() ?: 0)).mapNotNull { pos ->
            EtaReasoningEffort.fromWire(rawLevels?.optJSONObject(pos)?.opt("effort") as? String)
        }.distinct()
        val reasoning = if (levels.isEmpty()) null else EtaReasoningOptions(slug, levels)
        item.optInt("priority", index) to EtaCodexModel(slug, name, item.opt("supports_reasoning_summaries") == true, reasoning)
    }.sortedBy { it.first }.map { it.second }.distinctBy { it.slug }
}
