package dev.omalauncher.eta

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaCodexInputTest {
    private val thread = UUID.randomUUID().toString()
    private val request = UUID.randomUUID().toString()
    private val wire = mutableListOf<JSONObject>()
    private val protocol = EtaLocalCodexProtocol { wire += JSONObject(it) }
    private fun obj(vararg values: Pair<String, Any>) = JSONObject(values.toMap())
    private fun result(payload: JSONObject) =
        protocol.read(obj("id" to wire.last().get("id"), "result" to payload).toString())
    private fun start(ack: Boolean = true) {
        protocol.open(null, "/root", "Help")
        result(obj("userAgent" to "omalauncher_eta/0.136.0 (Linux; aarch64)"))
        result(obj("thread" to obj("id" to thread)))
        protocol.configuredTurn("change", emptyList(), EtaConsoleSettings(), null, clientUserMessageId = request)
        assertEquals(request, wire.last().getJSONObject("params").getString("clientUserMessageId"))
        if (ack) result(obj("turn" to obj("id" to "a")))
    }
    private fun row(id: String) = obj("id" to id, "header" to "Pick", "question" to "What?", "isOther" to false,
        "options" to JSONArray().put(obj("label" to "A", "description" to "Alpha")).put(obj("label" to "B")))
    private fun ask(rpc: Any, blocking: Boolean = true, questions: JSONArray = JSONArray().put(row("choice")), turn: String = "a") =
        protocol.read(obj("method" to "item/tool/requestUserInput", "id" to rpc, "params" to obj("threadId" to thread,
            "turnId" to turn, "itemId" to "prompt-$rpc", "questions" to questions, "isBlocking" to blocking)).toString())
    private fun resolve(rpc: Any) = protocol.read(obj("method" to "serverRequest/resolved",
        "params" to obj("threadId" to thread, "requestId" to rpc)).toString())

    @Test fun oldAndUnknownServersReceiveOnlyOriginalFieldsEvenWithAnAttemptId() {
        for (agent in listOf("", "codex_cli_rs/0.135.0 (Linux)", "custom/0.136.0-alpha.1", "fixture")) {
            val messages = mutableListOf<JSONObject>()
            val legacy = EtaLocalCodexProtocol { messages += JSONObject(it) }
            fun response(result: JSONObject) = legacy.read(obj("id" to messages.last().get("id"), "result" to result).toString())
            legacy.open(null, "/root", "Help")
            response(obj("userAgent" to agent))
            response(obj("thread" to obj("id" to thread)))
            legacy.configuredTurn("change", emptyList(), EtaConsoleSettings(), null, clientUserMessageId = request)
            assertEquals(setOf("threadId", "input"), messages.last().getJSONObject("params").keys().asSequence().toSet())
            assertNull(legacy.interruptedTurn())
            response(obj("turn" to obj("id" to "a")))
            assertEquals(EtaCodexReadback(thread, "a"), legacy.interruptedTurn())
            legacy.read(obj("method" to "turn/started", "params" to obj("threadId" to thread,
                "turn" to obj("id" to "a", "status" to "inProgress"))).toString())
            assertTrue(legacy.steer("receipt", "clarify"))
            assertEquals(setOf("threadId", "expectedTurnId", "input"),
                messages.last().getJSONObject("params").keys().asSequence().toSet())
        }
    }

    @Test fun rejectingAnOptionalFieldNeverResubmitsThePrompt() {
        start(ack = false)
        val rejection = obj("id" to wire.last().get("id"), "error" to obj("code" to -32602, "message" to "invalid params"))
        val events = protocol.read(rejection.toString())
        assertTrue(events.last() is EtaLocalCodexEvent.Failed)
        assertNull(protocol.interruptedTurn())
        assertEquals(1, wire.count { it.optString("method") == "turn/start" })
    }

    @Test fun blockingAndOptionalQuestionsMapByTheirOwnRequestAndQuestionIds() {
        start()
        val before = wire.size
        val optional = ask(1, false).single() as EtaLocalCodexEvent.Approval
        val questions = JSONArray().put(row("second")).put(obj("id" to "first", "question" to "Where?"))
        val blocking = ask("1", questions = questions).single() as EtaLocalCodexEvent.Approval
        assertTrue(ask("1").isEmpty())
        assertFalse(optional.blocking)
        assertTrue(blocking.blocking)
        assertNotEquals(optional.id, blocking.id)
        assertFalse(protocol.answer(blocking.id, true))
        assertFalse(protocol.answerQuestion(blocking.id, mapOf(0 to "B")))
        assertFalse(protocol.answerQuestion(optional.id, mapOf(0 to "Other")))
        assertEquals(before, wire.size)
        assertTrue(protocol.answerQuestion(blocking.id, mapOf(1 to "/root/path", 0 to "B")))
        assertEquals("1", wire.last().get("id"))
        val answers = wire.last().getJSONObject("result").getJSONObject("answers")
        assertEquals("B", answers.getJSONObject("second").getJSONArray("answers").getString(0))
        assertEquals("/root/path", answers.getJSONObject("first").getJSONArray("answers").getString(0))
        assertFalse(protocol.answerQuestion(blocking.id, null))
        assertTrue(protocol.answerQuestion(optional.id, null))
        assertEquals(1, wire.last().get("id"))
        assertEquals(0, wire.last().getJSONObject("result").getJSONObject("answers").length())
    }

    @Test fun resolvedEarlyWithdrawnAndStoppedPromptsCannotReceiveLateAnswers() {
        start(ack = false)
        assertTrue(ask(77).isEmpty())
        resolve(77)
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted), result(obj("turn" to obj("id" to "a"))))
        val first = ask("old").single() as EtaLocalCodexEvent.Approval
        resolve("old")
        assertFalse(protocol.answerQuestion(first.id, mapOf(0 to "B")))
        val second = ask("next").single() as EtaLocalCodexEvent.Approval
        protocol.interrupt()
        assertFalse(protocol.answerQuestion(second.id, mapOf(0 to "B")))
        assertTrue(wire.none { it.has("result") })
    }

    @Test fun unsafeOrMisroutedQuestionsNeverBecomeAuthorizationRequests() {
        start()
        val duplicate = JSONArray().put(row("a")).put(row("a"))
        val secret = JSONArray().put(row("token").put("isSecret", true))
        assertTrue(ask(31, questions = duplicate).isEmpty())
        assertTrue(ask(32, questions = secret).isEmpty())
        assertTrue(ask(33, turn = "different").isEmpty())
        assertTrue(wire.takeLast(3).all { it.has("error") && !it.has("result") })
        val other = JSONArray().put(row("name").put("isOther", true))
        val question = ask(34, questions = other).single() as EtaLocalCodexEvent.Approval
        assertTrue(protocol.answerQuestion(question.id, mapOf(0 to "my own input")))
    }

    @Test fun clientIdsProtectReadbackBothBeforeAndAfterAcceptance() {
        start(ack = false)
        val before = requireNotNull(protocol.interruptedTurn())
        result(obj("turn" to obj("id" to "a")))
        val after = requireNotNull(protocol.interruptedTurn())
        fun page(id: String?, turn: String = "a") = obj("data" to JSONArray().put(obj(
            "id" to turn, "status" to "completed", "itemsView" to "full", "items" to JSONArray()
                .put(obj("type" to "userMessage").put("clientId", id))
                .put(obj("type" to "agentMessage", "phase" to "final_answer", "text" to "done")))))
        assertNull(before.finalAnswer(page(null)))
        assertNull(before.finalAnswer(page("other")))
        assertEquals("done", before.finalAnswer(page(request))?.text)
        assertNull(after.finalAnswer(page("other")))
        assertNull(after.finalAnswer(page(request, "other")))
        assertEquals("done", after.finalAnswer(page(null))?.text)
        assertEquals("done", after.finalAnswer(page(request))?.text)
        protocol.read(obj("method" to "turn/started", "params" to obj("threadId" to thread,
            "turn" to obj("id" to "a", "status" to "inProgress"))).toString())
        assertTrue(protocol.steer("receipt", "clarify"))
        assertEquals("receipt", wire.last().getJSONObject("params").getString("clientUserMessageId"))
        assertNull(protocol.interruptedTurn())
        assertEquals(1, wire.count { it.optString("method") == "turn/start" })
    }
}
