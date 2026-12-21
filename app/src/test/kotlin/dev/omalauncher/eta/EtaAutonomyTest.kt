package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentLoop
import dev.omalauncher.eta.vendor.withoutDuplicateResults
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAutonomyTest {
    private fun call(id: String, tool: String, parameters: String) = JSONObject()
        .put("finish_reason", "tool_calls").put("tool_calls", JSONArray().put(
            JSONObject().put("type", "function").put("id", id).put("function",
                JSONObject().put("name", tool).put("arguments", parameters))))

    private fun answer(label: String) = JSONObject().put("finish_reason", "stop").put("content", label)
    private fun ask() = JSONArray().put(JSONObject().put("role", "user").put("content", "Check my project"))
    private val pending = call("start", ETA_PLAN, """{"in_progress":"read","pending":["check"]}""")
    private val received = mutableListOf<String>()
    private var transcript = emptyList<EtaMessage>()
    private var executions = 0

    private fun turn(vararg replies: JSONObject, enabled: Boolean = true, outcome: EtaToolResult = EtaToolResult("ok")): String {
        val tools = object : EtaTools {
            override val specs = listOf("arch_read_file", ANDROID_ACTION).map { EtaToolSpec(it, it, JSONObject()) }
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                executions++
                return outcome
            }
        }
        val control = EtaApiControl(continuity = EtaContinuity({ enabled }) { false })
        return runBlocking {
            AgentLoop(ask(), tools, EtaProviderId.OPENAI, { n, messages, _ ->
                received += messages.toString()
                replies[n - 1]
            }, { transcript = it }, {}, control = control).run()
        }
    }

    @Test fun unfinishedPlanGetsOneTransientReviewAndKeepsTheOriginalRequest() {
        val reply = turn(pending, answer("premature"), call("inspect", "arch_read_file", "{}"),
            call("verified", ETA_PLAN, """{"completed":["read","check"]}"""), answer("verified"))
        assertEquals("verified", reply)
        assertEquals(1, executions)
        assertEquals(1, received.count { "2 open steps" in it })
        assertTrue(received.all { "Check my project" in it })
        assertFalse(transcript.any { "open steps" in it.text || "premature" in it.text })
    }

    @Test fun unresolvedPlanCannotTriggerEndlessReviews() {
        assertEquals("blocked", turn(pending, answer("early"), answer("blocked")))
        assertEquals(3, received.size)
    }

    @Test fun noExtraInferenceOnRefusalOrInMeteredMode() {
        assertEquals("no", turn(pending, answer("no").put("refusal", "no")))
        assertEquals("normal", turn(pending, answer("normal"), enabled = false))
        assertEquals(4, received.size)
    }

    @Test fun staleFrameGetsOneChanceToReplanWithoutReplayingTheGesture() {
        val moved = EtaToolResult("""{"status":"not_dispatched","reason":"screen_changed"}""", isError = true)
        assertEquals("manual", turn(call("old", ANDROID_ACTION, "{}"), answer("stale"), answer("manual"), outcome = moved))
        assertEquals(1, executions)
        assertTrue("fresh frame" in received.last())
    }

    @Test fun clarificationAndInterruptedReviewKeepTheLastAnswer() {
        assertEquals("Which file?", turn(pending, answer("Which file?")))
        assertThrows(IndexOutOfBoundsException::class.java) { turn(pending, answer("Blocked on login")) }
        assertEquals("Blocked on login", transcript.last().text)
        assertTrue("Blocked on login" in received.last())
    }

    @Test fun noRetryAfterUnknownResultOrDenial() {
        for (unknown in listOf(true, false)) {
            assertEquals("check manually", turn(pending, call("read", "arch_read_file", "{}"), answer("check manually"),
                outcome = EtaToolResult("unavailable", isError = true, outcomeUnknown = unknown)))
        }
        assertEquals(2, executions)
    }

    @Test fun repeatedLongResultsShareOnlyTheWireRepresentationOfTheCurrentTurn() {
        val body = JSONObject().put("ok", true).put("result", "long".repeat(1800)).toString()
        fun tool(id: String) = JSONObject().put("role", "tool").put("tool_call_id", id).put("content", body)
        val rows = JSONArray().put(tool("old")).put(ask().get(0)).put(tool("a")).put(tool("b")).put(tool("c"))
        val wire = rows.withoutDuplicateResults()
        for (i in listOf(0, 4)) assertEquals(body, wire.getJSONObject(i).getString("content"))
        for (i in 2..3) {
            assertEquals("c", JSONObject(wire.getJSONObject(i).getString("content")).getString("identical_result_in_tool_call"))
            assertEquals(body, rows.getJSONObject(i).getString("content"))
        }
        assertTrue(wire.toString().length + 13000 < rows.toString().length)
        assertSame(wire, wire.withoutDuplicateResults())
    }

    @Test fun aToolJournalDoesNotHideTheAnswerOrResurrectAnEarlierTurn() {
        val rows = listOf(EtaMessage("user", "check"), EtaMessage("assistant", "verified"), EtaMessage("activity", ""))
        assertEquals("verified", etaSkillAnswer(rows))
        assertNull(etaSkillAnswer(rows + EtaMessage("user", "new request") + EtaMessage("activity", "")))
    }

    @Test fun noteSizeAndAccountingPreserveTheMainRun() {
        val raw = "x".repeat(ETA_WIRE_PROMPT_LIMIT)
        assertEquals(raw, etaPromptWithNotes(raw, "helper notes"))
        assertEquals("request", etaPromptWithNotes("request", ""))
        assertTrue(etaPromptWithNotes("request", "helper notes").endsWith("\nrequest"))
        val member = EtaTeamMemberProgress(EtaTeamRole.Review, "review",
            usage = EtaWorkshopUsage(1, 1, 12, EtaTokenBreakdown(7, 5, null)))
        val run = EtaRunTelemetry(1L, reportedTokens = 11, usageReports = 1, lastInputTokens = 10,
            breakdown = EtaTokenBreakdown(10, 1, 5), breakdownReports = 1)
        val combined = run.including(EtaTeamProgress(listOf(member)))
        assertEquals(23L, combined.reportedTokens)
        assertEquals(2, combined.usageReports)
        assertEquals(10L, combined.lastInputTokens)
        assertEquals(17L, combined.breakdown?.input)
        assertEquals(6L, combined.breakdown?.output)
        assertSame(run, run.including(null))
    }
}
