package dev.omalauncher.eta

import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class EtaCodexReconnect(
    private val continuity: EtaContinuity,
    private val signal: (EtaNetworkRecovery) -> Unit,
    private val prepare: suspend (EtaCodexReadback) -> Boolean,
) {
    private var attempted = false

    suspend fun resume(
        protocol: EtaLocalCodexProtocol, pipes: ConsolePipes, caller: CoroutineContext, failure: EtaLocalCodexEvent.Failed,
    ): Boolean {
        if (failure.reason != "turn_failed" || !continuity.enabled()) return false
        val proof = protocol.streamProof() ?: return false
        suspend fun blocked(): Boolean {
            withContext(caller) { signal(EtaNetworkRecovery.Blocked) }
            return false
        }
        if (attempted || !proof.eligible) return blocked()
        attempted = true
        withContext(caller) { signal(EtaNetworkRecovery.Waiting) }
        val connected = withTimeoutOrNull(120_000L) { continuity.waitForRetry(etaRetryDelay(0)) }
        if (connected != true || !continuity.enabled()) return blocked()
        val verified = try {
            withTimeoutOrNull(5_000L) {
                val rpc = protocol.requestLastTurn(proof.key.thread)
                proof.verify(rpc) { pipes.incoming.receive() }
            }
        } catch (_: JSONException) {
            false
        } catch (_: EtaLocalCodexFailure) {
            false
        }
        if (verified != true || !continuity.enabled()) return blocked()
        val next = EtaCodexReadback(proof.key.thread, "", UUID.randomUUID().toString())
        return withContext(caller) {
            if (!continuity.enabled() || !prepare(next) || !continuity.enabled()) {
                signal(EtaNetworkRecovery.Blocked)
                return@withContext false
            }
            currentCoroutineContext().ensureActive()
            protocol.continueVerified(proof, next)
            signal(EtaNetworkRecovery.Resuming)
            true
        }
    }
}

internal class EtaCodexStreamProof(val key: EtaCodexReadback, private val lateWriteId: Int?) {
    private var userItem: String? = null
    private var inputCompleted = false
    private var unsafe = false
    private var disconnected = false
    private var failed = false
    private var completed = false

    val networkFailure get() = disconnected && failed
    val eligible get() = networkFailure && !unsafe && inputCompleted && userItem != null && key.valid && key.clientMessage != null && key.turn.isNotBlank()

    fun block() {
        unsafe = true
    }

    fun checkStart(turn: JSONObject?) {
        if (turn == null || turn.opt("id") != key.turn || turn.opt("status") != "inProgress" ||
            !turn.isNull("error") || !turn.isNull("rootTurnId") && turn.opt("rootTurnId") != key.turn ||
            !turn.isNull("threadId") && turn.opt("threadId") != key.thread ||
            turn.has("items") && turn.optJSONArray("items")?.length() != 0) block()
    }

    fun observe(method: String, data: JSONObject) {
        if (unsafe && method != "error" && method != "turn/completed") return
        when (method) {
            "turn/started" -> checkStart(data.optJSONObject("turn"))
            "item/started", "item/completed" -> {
                val item = data.optJSONObject("item")
                val id = item?.opt("id") as? String
                if (item == null || id.isNullOrBlank() || id.length > 256 || item.opt("type") != "userMessage" ||
                    item.opt("clientId") != key.clientMessage || userItem != null && userItem != id) block()
                else {
                    if (inputCompleted || method == "item/started" && userItem != null) block()
                    userItem = id
                    inputCompleted = method == "item/completed"
                }
            }
            "error" -> {
                val error = data.optJSONObject("error")
                when (data.opt("willRetry")) {
                    true -> if (isDisconnect(error)) disconnected = true else block()
                    false -> failed = terminalNetworkError(error)
                    else -> block()
                }
            }
            "turn/completed" -> {
                completed = endedWithFailedInput(data.optJSONObject("turn"))
                failed = completed
            }
            else -> block()
        }
    }

    private fun isDisconnect(error: JSONObject?): Boolean {
        val code = EtaDiagnosticsIssue.codexError(error) ?: return false
        return code.issue == EtaDiagnosticsIssue.Network &&
            code.connection?.code in setOf(EtaCodexConnectionCode.StreamDisconnected, EtaCodexConnectionCode.StreamConnectionFailed)
    }

    private fun terminalNetworkError(error: JSONObject?): Boolean = isDisconnect(error) ||
        disconnected && error?.opt("codexErrorInfo") == "other" &&
            error.optString("message").startsWith("stream disconnected before completion:")

    private fun failedTurn(turn: JSONObject?): Boolean = turn != null && turn.opt("id") == key.turn &&
        (turn.isNull("threadId") || turn.opt("threadId") == key.thread) &&
        (turn.isNull("rootTurnId") || turn.opt("rootTurnId") == key.turn) &&
        turn.opt("status") == "failed" && terminalNetworkError(turn.optJSONObject("error"))

    private fun endedWithFailedInput(turn: JSONObject?): Boolean {
        if (turn == null || !failedTurn(turn)) return false
        val items = turn.optJSONArray("items") ?: return turn.isNull("items")
        return items.length() == 0 || onlyOriginalUser(items)
    }

    private fun onlyOriginalUser(items: JSONArray): Boolean {
        val item = items.optJSONObject(0) ?: return false
        return items.length() == 1 && item.opt("type") == "userMessage" &&
            item.opt("id") == userItem && item.opt("clientId") == key.clientMessage
    }

    suspend fun verify(rpc: Int, receive: suspend () -> ConsoleInput): Boolean {
        if (!eligible) return false
        var pendingWrite = lateWriteId
        repeat(32) {
            val input = receive()
            if (input is ConsoleInput.TurnWritten && input.id == pendingWrite) {
                pendingWrite = null
                return@repeat
            }
            val line = input as? ConsoleInput.Line ?: return false
            val msg = JSONObject(line.text)
            if (msg.has("id")) {
                if (msg.opt("id") != rpc || msg.has("method") || !msg.isNull("error") || !completed) return false
                val page = msg.optJSONObject("result")?.optJSONArray("data") ?: return false
                val turn = page.optJSONObject(0) ?: return false
                if (page.length() != 1 || !failedTurn(turn) || turn.opt("itemsView") != "full") return false
                val items = turn.optJSONArray("items") ?: return false
                return onlyOriginalUser(items)
            }
            when (msg.opt("method")) {
                "turn/completed" -> {
                    val data = msg.optJSONObject("params") ?: return false
                    if (completed || data.opt("threadId") != key.thread || !endedWithFailedInput(data.optJSONObject("turn"))) return false
                    completed = true
                }
                "thread/status/changed", "account/rateLimits/updated" -> Unit
                else -> return false
            }
        }
        return false
    }
}
