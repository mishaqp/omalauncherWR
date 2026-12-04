package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaLocalCodexProtocolTest {
    private val thread = "0be3138e-c821-448d-8f4d-6afc19051ed9"
    private val turn = "turn-1"
    private val wire = mutableListOf<JSONObject>()
    private val link = EtaLocalCodexProtocol { wire += JSONObject(it) }
    private fun obj(vararg values: Pair<String, Any>): JSONObject = JSONObject(values.toMap())
    private fun reply(id: Any, result: JSONObject): List<EtaLocalCodexEvent> =
        link.read(obj("id" to id, "result" to result).toString())
    private fun read(method: String, params: JSONObject, id: Any? = null): List<EtaLocalCodexEvent> =
        link.read(obj("method" to method, "params" to params).apply { if (id != null) put("id", id) }.toString())
    private fun scoped(vararg v: Pair<String, Any>) = obj("threadId" to thread, "turnId" to turn, *v)
    private fun open(resume: String? = null) {
        link.open(resume, "/root/guest folder", "Use the launcher's tools")
        assertEquals("initialize", wire.single().getString("method"))
        reply(wire.last().get("id"), JSONObject())
    }
    private fun ready() {
        open()
        val p = wire.last().getJSONObject("params")
        assertEquals("untrusted", p.getString("approvalPolicy"))
        assertFalse(p.has("sandbox"))
        assertEquals("/root/guest folder", p.getString("cwd"))
        assertEquals(listOf(EtaLocalCodexEvent.Ready(thread)), reply(wire.last().get("id"), obj("thread" to obj("id" to thread))))
    }
    private fun running() {
        ready()
        link.turn("Build a launcher widget", emptyList())
        reply(wire.last().get("id"), obj("turn" to obj("id" to turn)))
    }
    private fun delta(text: String, id: String = "reply") =
        read("item/agentMessage/delta", scoped("itemId" to id, "delta" to text))
    private fun item(method: String, vararg fields: Pair<String, Any>) = read("item/$method", scoped("item" to obj(*fields)))
    private fun finished(status: String) = read("turn/completed", obj("threadId" to thread, "turn" to obj("id" to turn, "status" to status)))

    @Test fun failedOrMismatchedResumeNeverCreatesAnotherThread() {
        open(thread)
        assertEquals(listOf("initialize", "initialized", "thread/resume"), wire.map { it.getString("method") })
        assertEquals(thread, wire.last().getJSONObject("params").getString("threadId"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed")), reply(wire.last().get("id"), obj("thread" to obj("id" to "different"))))
        assertEquals(3, wire.size)
        assertTrue(runCatching { link.turn("hello", emptyList()) }.isFailure)
    }

    @Test fun imageAndTextGoThroughTheSameGuestTurnWithoutRemoteIdOrShellInterpolation() {
        ready()
        link.turn("Посмотри", listOf(EtaAttachment.Image("a.jpg", byteArrayOf(-1,-40,-1,-39)), EtaAttachment.Text("note", "hello")))
        val p = wire.last().getJSONObject("params")
        val parts = p.getJSONArray("input")
        val values = (0 until parts.length()).map(parts::getJSONObject)
        assertEquals(thread, p.getString("threadId"))
        assertTrue(values.any { it.optString("type") == "image" && it.getString("url") == "data:image/jpeg;base64,/9j/2Q==" })
        assertTrue(values.any { it.optString("type") == "text" && it.getString("text").contains("untrusted") && it.getString("text").contains("hello") })
        assertFalse(p.has("sandboxPolicy") || p.has("model") || p.has("effort"))
    }

    @Test fun exactTurnFiltersNotificationsAndFinalAnswerUsesCompletedItemWithoutRepeatingDeltas() {
        ready()
        link.turn("hi", emptyList())
        val start = wire.last().get("id")
        assertTrue(delta("до ").isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Text("до ")), reply(start, obj("turn" to obj("id" to turn))))
        assertTrue(read("item/agentMessage/delta", scoped("turnId" to "else", "itemId" to "foreign", "delta" to "private")).isEmpty())
        assertTrue(read("item/agentMessage/delta", scoped("threadId" to "other", "itemId" to "foreign", "delta" to "private")).isEmpty())
        delta("конца")
        item("completed", "type" to "agentMessage", "id" to "reply", "phase" to "final_answer", "text" to "до конца.")
        assertEquals(listOf(EtaLocalCodexEvent.Done("до конца.")), finished("completed"))
        assertTrue(delta("late").isEmpty())
    }

    @Test fun approvalsAreOneShotScopedAndUnsupportedRequestsNeverGrantAnything() {
        running()
        val command = scoped("itemId" to "sh", "command" to "pwd", "cwd" to "/root")
        val ask = read("item/commandExecution/requestApproval", command, "a").single() as EtaLocalCodexEvent.Approval
        assertTrue(ask.detail.contains("pwd"))
        assertTrue(link.answer(ask.id, false))
        assertEquals("decline", wire.last().getJSONObject("result").getString("decision"))
        assertFalse(link.answer(ask.id, true))
        val next = read("item/commandExecution/requestApproval", command, 44).single() as EtaLocalCodexEvent.Approval
        assertTrue(link.answer(next.id, true))
        assertEquals("accept", wire.last().getJSONObject("result").getString("decision"))
        assertEquals(44, wire.last().getInt("id"))
        assertTrue(read("item/commandExecution/requestApproval", scoped("turnId" to "stale", "itemId" to "sh","command" to "pwd"), 45).isEmpty())
        assertEquals("decline", wire.last().getJSONObject("result").getString("decision"))
        read("item/permissions/requestApproval", scoped("permissions" to obj("network" to true)), 25)
        assertEquals(-32601, wire.last().getJSONObject("error").getInt("code"))
        read("item/fileChange/requestApproval", scoped("itemId" to "unknown", "grantRoot" to "/"), 26)
        assertEquals("decline", wire.last().getJSONObject("result").getString("decision"))
    }

    @Test fun fileApprovalListsActualPathsAndInterruptBeforeAcknowledgementUsesOnlyTheAcceptedTurnId() {
        ready()
        link.turn("hi", emptyList())
        val start = wire.last().get("id")
        link.interrupt()
        assertEquals("turn/start", wire.last().getString("method"))
        reply(start, obj("turn" to obj("id" to turn)))
        assertEquals("turn/interrupt", wire.last().getString("method"))
        assertEquals(turn, wire.last().getJSONObject("params").getString("turnId"))
        link.interrupt()
        assertEquals(1, wire.count { it.optString("method") == "turn/interrupt" })
        assertEquals(listOf(EtaLocalCodexEvent.Interrupted), finished("interrupted"))
    }

    @Test fun concreteFileApprovalNeverShowsPatchContentsOrApprovesAfterTurnEnds() {
        running()
        val change = obj("path" to "/root/clock.owl", "kind" to obj("type" to "update"), "diff" to "secret-file-content")
        val events = item("started", "type" to "fileChange", "id" to "edit", "changes" to JSONArray().put(change))
        assertEquals("fileChange", (events.single() as EtaLocalCodexEvent.Activity).kind)
        val ask = read("item/fileChange/requestApproval", scoped("itemId" to "edit"), 54).single() as EtaLocalCodexEvent.Approval
        assertTrue(ask.detail.contains("/root/clock.owl"))
        assertFalse(ask.detail.contains("secret-file-content"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("turn_failed")), finished("failed"))
        assertFalse(link.answer(ask.id, true))
    }

    @Test fun anActiveResumedThreadIsNeverCommandeered() {
        open(thread)
        val info = obj("id" to thread, "status" to obj("type" to "active", "activeFlags" to JSONArray()))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("thread_busy")), reply(wire.last().get("id"), obj("thread" to info)))
        assertTrue(runCatching { link.turn("hello", emptyList()) }.isFailure)
        assertFalse(wire.any { it.optString("method") == "turn/start" })
    }

    @Test fun serverResolutionInvalidatesTheApprovalAndFatalErrorsAreBoundToThisTurn() {
        running()
        val ask = read("item/commandExecution/requestApproval", scoped("itemId" to "sh", "command" to "pwd"), 17)
            .single() as EtaLocalCodexEvent.Approval
        read("serverRequest/resolved", obj("threadId" to thread, "requestId" to 17))
        assertFalse(link.answer(ask.id, true))
        val retry = read("error", scoped("willRetry" to true, "error" to obj("message" to "provider details")))
        assertEquals("retry", (retry.single() as EtaLocalCodexEvent.Activity).kind)
        assertTrue(read("error", scoped("turnId" to "foreign", "willRetry" to false)).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("turn_failed")), read("error", scoped("willRetry" to false)))
        assertTrue(finished("failed").isEmpty())
    }

    @Test fun modelsAndEffortComeFromTheLocalCatalogueAndUseTurnOverrides() {
        ready()
        link.listModels()
        val model = obj("id" to "test", "model" to "local-test", "displayName" to "Local model", "hidden" to false,
            "supportedReasoningEfforts" to JSONArray().put(obj("reasoningEffort" to "high")).put(obj("reasoningEffort" to "future-unknown")))
        val models = reply(wire.last().get("id"), obj("data" to JSONArray().put(model))).single() as EtaLocalCodexEvent.Models
        assertEquals(listOf(EtaReasoningEffort.HIGH), models.models.single().reasoning?.levels)
        assertTrue(runCatching { link.turn("hi", emptyList(), "local-test", EtaReasoningEffort.MAX) }.isFailure)
        link.turn("hi", emptyList(), "local-test", EtaReasoningEffort.HIGH)
        assertEquals("high", wire.last().getJSONObject("params").getString("effort"))
    }
}
