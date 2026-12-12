package dev.omalauncher.eta

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_TRACE_LIMIT = 256
private const val STREAM_GAP_MS = 2_000L
private val aliasPattern = Regex("[0-9a-f]{24}")

internal fun etaSessionTag(files: EtaPrivateFiles, agent: String, session: String): String = files.locked {
    val key = files.read("alias-key.bin", 32) ?: ByteArray(32).also {
        SecureRandom().nextBytes(it)
        files.write("alias-key.bin", it)
    }
    require(key.size == 32)
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    mac.doFinal("$agent\u0000$session".toByteArray()).take(12).joinToString("") { "%02x".format(it) }
}

internal fun etaValidSessionTag(value: Any?): String? = (value as? String)?.takeIf(aliasPattern::matches)

internal enum class EtaTraceStatus { Running, Completed, Failed, Interrupted }

internal data class EtaTraceCall(
    val category: EtaToolCategory,
    val startMs: Long?,
    val endMs: Long?,
    val status: EtaTraceStatus,
    val repeats: Int,
) {
    fun json() = JSONObject().put("action", category.wire).putOpt("start_ms", startMs)
        .putOpt("end_ms", endMs).put("status", status.name).putOpt("repeated_reads", repeats.takeIf { it > 0 })

    companion object {
        fun decode(data: JSONObject): EtaTraceCall? {
            val kind = EtaToolCategory.entries.firstOrNull { it.wire == data.opt("action") } ?: return null
            val status = EtaTraceStatus.entries.firstOrNull { it.name == data.opt("status") } ?: return null
            val start = data.optLong("start_ms", -1).takeIf { it >= 0 }
            val end = data.optLong("end_ms", -1).takeIf { it >= (start ?: 0) }
            if ((status == EtaTraceStatus.Running) != (end == null) || start == null && end == null) return null
            return EtaTraceCall(kind, start, end, status, data.optInt("repeated_reads", 0).coerceIn(0, 16))
        }
    }
}

internal data class EtaTraceSnapshot(
    val toolCount: Int, val failedTools: Int, val repeatedReads: Int,
    val setupMs: Long, val toolsMs: Long, val userMs: Long, val streamMs: Long,
    val unattributedMs: Long, val longestGapMs: Long, val calls: List<EtaTraceCall>,
) {
    fun json() = JSONObject().put("tool_count", toolCount).put("failed_tools", failedTools)
        .put("repeated_reads", repeatedReads).put("setup_ms", setupMs).put("tools_ms", toolsMs)
        .put("user_wait_ms", userMs).put("text_stream_ms", streamMs).put("unattributed_ms", unattributedMs)
        .put("longest_gap_ms", longestGapMs).put("omitted_calls", toolCount - calls.size)
        .put("timeline", JSONArray(calls.map(EtaTraceCall::json)))

    companion object {
        fun decode(data: JSONObject): EtaTraceSnapshot? {
            val count = data.optInt("tool_count", -1).takeIf { it >= 0 } ?: return null
            val timeline = data.optJSONArray("timeline") ?: return null
            val start = (timeline.length() - minOf(count, ETA_TRACE_LIMIT)).coerceAtLeast(0)
            val calls = (start until timeline.length()).mapNotNull { timeline.optJSONObject(it)?.let(EtaTraceCall::decode) }
            fun time(key: String) = data.optLong(key, 0).coerceAtLeast(0)
            return EtaTraceSnapshot(count, data.optInt("failed_tools", 0).coerceIn(0, count),
                data.optInt("repeated_reads", 0).coerceAtLeast(0), time("setup_ms"), time("tools_ms"),
                time("user_wait_ms"), time("text_stream_ms"), time("unattributed_ms"), time("longest_gap_ms"), calls)
        }
    }
}

internal class EtaRunTrace(private val began: Long) {
    private var cursor = began
    private var apiStep = 0
    private var dispatched = false
    private var waiting = false
    private var lastText = false
    private var setupMs = 0L
    private var toolsMs = 0L
    private var userMs = 0L
    private var streamMs = 0L
    private var longestGapMs = 0L
    private var total = 0
    private var failed = 0
    private var repeats = 0
    private val seen = linkedSetOf<String>()
    private val calls = linkedMapOf<String, EtaTraceCall>()
    private val pending = mutableMapOf<String, EtaToolClassification>()

    private fun advance(now: Long, text: Boolean = false) {
        val delta = (now - cursor).coerceAtLeast(0)
        when {
            waiting -> userMs += delta
            pending.isNotEmpty() -> toolsMs += delta
            !dispatched -> setupMs += delta
            text && lastText && delta <= STREAM_GAP_MS -> streamMs += delta
            else -> longestGapMs = maxOf(longestGapMs, delta)
        }
        lastText = text
        cursor = maxOf(cursor, now)
    }

    fun dispatch(now: Long) {
        advance(now)
        dispatched = true
    }

    fun text(now: Long) {
        advance(now, text = true)
        dispatched = true
    }

    fun waiting(value: Boolean, now: Long) {
        advance(now)
        waiting = value
    }

    fun tool(id: String, info: EtaToolClassification, complete: Boolean, error: Boolean, now: Long) {
        val old = calls[id]
        if (old != null && old.status != EtaTraceStatus.Running) return
        dispatch(now)
        if (old == null) {
            if (calls.size >= ETA_TRACE_LIMIT) {
                val evict = calls.keys.firstOrNull { it !in pending } ?: return
                calls.remove(evict)
            }
            total++
        }
        val prior = pending[id]
        val action = when {
            prior == null -> info
            info.category in setOf(EtaToolCategory.Command, EtaToolCategory.Other) -> prior
            info.readKeys.isEmpty() && prior.readKeys.isNotEmpty() && info.category == prior.category -> prior
            else -> info
        }
        val startMs = old?.startMs ?: (cursor - began).takeUnless { complete }
        if (!complete) {
            pending[id] = action
            calls[id] = EtaTraceCall(action.category, startMs, null, EtaTraceStatus.Running, 0)
            return
        }
        pending.remove(id)
        if (action.category == EtaToolCategory.Write || action.category == EtaToolCategory.Install) seen.clear()
        if (error) failed++
        var duplicates = 0
        if (!error) for (key in action.readKeys) {
            if (!seen.add(key)) duplicates++
            if (seen.size > 512) seen.remove(seen.first())
        }
        repeats += duplicates
        val status = if (error) EtaTraceStatus.Failed else EtaTraceStatus.Completed
        calls[id] = EtaTraceCall(action.category, startMs, cursor - began, status, duplicates)
    }

    fun record(event: EtaLocalCodexEvent, now: Long) {
        when (event) {
            EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted, EtaLocalCodexEvent.TurnActive,
            EtaLocalCodexEvent.ModelActivity, EtaLocalCodexEvent.CheckingReply, is EtaLocalCodexEvent.TurnRetry,
            is EtaLocalCodexEvent.PlanUpdated, is EtaLocalCodexEvent.Approval -> dispatch(now)
            is EtaLocalCodexEvent.Text -> if (event.delta.isNotEmpty()) text(now)
            is EtaLocalCodexEvent.Activity -> event.toolId?.let {
                tool(it, event.classification, event.completed, event.failed, now)
            }
            else -> Unit
        }
    }

    fun record(event: EtaEvent, now: Long) {
        when (event) {
            is EtaEvent.Progress -> if (event.phase == EtaPhase.Requesting) dispatch(now)
            is EtaEvent.Text -> if (event.delta.isNotEmpty()) text(now)
            is EtaEvent.Summary -> if (event.text.isNotEmpty()) text(now)
            is EtaEvent.ToolStarted -> tool((++apiStep).toString(), event.classification, false, false, now)
            is EtaEvent.ToolFinished -> {
                val id = apiStep.toString()
                tool(id, pending[id] ?: etaApiToolCategory(event.name), true, event.result.isError, now)
            }
        }
    }

    fun snapshot() = EtaTraceSnapshot(total, failed, repeats, setupMs, toolsMs, userMs, streamMs,
        cursor - began - setupMs - toolsMs - userMs - streamMs, longestGapMs, calls.values.toList())

    fun finish(now: Long): EtaTraceSnapshot {
        advance(now)
        for (id in pending.keys) calls[id] = calls.getValue(id).copy(endMs = cursor - began, status = EtaTraceStatus.Interrupted)
        pending.clear()
        return snapshot()
    }
}
