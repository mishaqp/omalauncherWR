package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.AgentLoop
import dev.omalauncher.eta.vendor.EtaRunLimitException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaToolLoopGuardTest {
    private val attempted = mutableListOf<String>()
    private val events = mutableListOf<EtaEvent>()
    private var checkpoint = emptyList<EtaMessage>()
    private val control = EtaApiControl()
    private val read = "arch_read_file" to """{"path":"file","cwd":"/root"}"""
    private val write = "owl_write" to """{"file":"sample.owl","source":"source"}"""

    private suspend fun replay(
        vararg batches: List<Pair<String, String>>,
        result: (JSONObject) -> EtaToolResult = { EtaToolResult("not found", isError = true) },
    ): String {
        val tools = object : EtaTools {
            override val specs = listOf("arch_read_file", "owl_write").map { EtaToolSpec(it, it, JSONObject()) }
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                attempted += name
                return result(arguments)
            }
        }
        return AgentLoop(JSONArray(), tools, EtaProviderId.OPENROUTER, { round, _, _ ->
            val batch = batches.getOrNull(round - 1)
            if (batch == null) JSONObject().put("finish_reason", "stop").put("content", "Done")
            else JSONObject().put("finish_reason", "tool_calls").put("tool_calls", JSONArray(batch.mapIndexed { i, (name, args) ->
                JSONObject().put("id", "call-$round-$i").put("type", "function")
                    .put("function", JSONObject().put("name", name).put("arguments", args))
            }))
        }, { checkpoint = it }, events::add, control = control).run()
    }

    private fun results() = AgentConversationCodec.restore(checkpoint, EtaProviderId.OPENROUTER)
        .filter { it.optString("role") == "tool" }.map { JSONObject(it.getString("content")) }

    @Test fun shellFailureDoesNotMeanTheCommandWasSideEffectFree() {
        val key = etaCallKey("arch_run", JSONObject().put("command", "append && false"))
        val action = EtaToolLoopGuard()
        action.receipt(key, "arch_run", JSONObject().put("ok", false).put("result", JSONObject().put("exitCode", 1)))
        action.record("read", "arch_read_file", EtaToolResult("done"))
        assertEquals("PREVIOUS_ATTEMPT", action.replayCode(key, "arch_run"))
        val checkpoint = action.checkpoint(listOf(EtaMessage("user", "change", liveClarification = true)))
        val restored = EtaToolLoopGuard()
        restored.restoreCheckpoint(JSONObject(checkNotNull(checkpoint.single().providerMessage)))
        assertEquals("PREVIOUS_ATTEMPT", restored.replayCode(key, "arch_run"))
        assertNull(restored.replayCode("different", "arch_run"))
    }

    @Test fun aLauncherErrorCanBeRepairedOnlyByAnActualCorrection() {
        val action = EtaToolLoopGuard()
        fun save(key: String, file: String, rejected: Boolean) {
            val result = JSONObject().put("file", file).put("diskStatus", "verified")
                .put("launcherStatus", if (rejected) "error" else "loaded")
            action.receipt(key, "owl_write", JSONObject().put("ok", !rejected).put("result", result))
        }
        save("one", "a.owl", true)
        assertEquals("PREVIOUS_ATTEMPT", action.replayCode("one", "owl_write"))
        save("two", "b.owl", false)
        assertTrue(action.requiresReview)
        save("three", "a.owl", false)
        assertFalse(action.requiresReview)
    }

    @Test fun workspaceDefaultCanBeOmittedWithoutChangingTheReplayKey() {
        val cmd = JSONObject().put("command", "touch file")
        val key = etaCallKey("arch_run", cmd, "/root/project")
        assertEquals(key, etaCallKey("arch_run", cmd.put("cwd", "/root/project").put("timeoutSeconds", 6), "/root/project"))
        assertNotEquals(key, etaCallKey("arch_run", cmd.put("cwd", "/root/other"), "/root/project"))
    }

    @Test fun reorderedArgumentsRedirectAfterTheSameErrorAndCloseAllSkippedCallsBeforeStopping() = runBlocking {
        val reordered = read.first to """{ "cwd": "/root", "path": "file" }"""
        val error = runCatching {
            replay(listOf(read), listOf(reordered), listOf(read), listOf(reordered, read))
        }.exceptionOrNull()
        assertTrue(error is EtaRunLimitException && error.toolLoop)
        assertEquals(listOf(read.first, read.first), attempted)
        assertEquals(2, events.filterIsInstance<EtaEvent.ToolStarted>().size)
        assertEquals(2, events.filterIsInstance<EtaEvent.ToolFinished>().size)
        val outcomes = results()
        assertEquals(5, outcomes.size)
        assertFalse(outcomes.first().has("hint"))
        assertTrue(outcomes[1].getString("hint").contains("read-only"))
        assertEquals("not found", outcomes[1].getString("result"))
        for (blocked in outcomes.drop(2)) assertEquals("TOOL_LOOP", blocked.getString("code"))
    }

    @Test fun blockedWriteDoesNotRunOrCreateASecondReceiptAndForcedInspectionAllowsRetry() = runBlocking {
        val force = read.first to """{"cwd":"/root","path":"file","forceRead":true}"""
        assertEquals("Done", replay(listOf(write, write), listOf(read, read), listOf(read, force), listOf(write)) {
            if (it.optBoolean("forceRead")) EtaToolResult("inspected") else EtaToolResult("failed", isError = true)
        })
        assertEquals(listOf(write.first, read.first, read.first, read.first, write.first), attempted)
        val starts = events.filterIsInstance<EtaEvent.ToolStarted>().filter { it.name == write.first }
        assertEquals(2, starts.size)
        assertTrue(starts.all { it.expectedWrite?.path?.endsWith("/widgets/sample.owl") == true })
        assertEquals(2, results().count { it.optString("code") == "TOOL_LOOP" })
    }

    @Test fun changingFailureOrSuccessfulPollNeverCountsAsARepeatedFailure() = runBlocking {
        assertEquals("Done", replay(*Array(8) { listOf(read) }) {
            EtaToolResult("check " + minOf(4, attempted.size), isError = attempted.size < 5)
        })
        assertEquals(8, attempted.size)
        assertFalse(results().any { it.has("hint") || it.has("code") })
    }

    @Test fun changedOwlFileBlocksTheNextWriteButCanStillBeInspected() = runBlocking {
        val replacement = "owl_write" to """{"file":"second.owl","source":"replacement"}"""
        replay(listOf(write), listOf(replacement), listOf(read)) { args ->
            if (args.has("source")) EtaToolResult("""{"status":"compiled_and_saved","diskStatus":"changed_since_save"}""")
            else EtaToolResult("read only")
        }
        assertEquals(listOf("owl_write", "arch_read_file"), attempted)
        val first = events.filterIsInstance<EtaEvent.ToolFinished>().first().result
        assertTrue(first.isError && first.outcomeUnknown)
        assertTrue(control.uncertainOutcome)
        assertEquals("OUTCOME_UNKNOWN", results()[0].getString("code"))
        assertEquals("OUTCOME_UNKNOWN", results()[1].getString("code"))
        assertFalse(results()[1].getBoolean("ok"))
    }

    @Test fun launcherCompileFailureAndPendingPreviewAreDifferentResults() = runBlocking {
        val receipt = """{"status":"compiled_and_saved","diskStatus":"verified","launcherStatus":"error"}"""
        replay(listOf(write)) { EtaToolResult(receipt) }
        assertFalse(results().single().getBoolean("ok"))
        assertTrue(events.filterIsInstance<EtaEvent.ToolFinished>().single().result.isError)
        assertFalse(events.filterIsInstance<EtaEvent.ToolFinished>().single().result.outcomeUnknown)
        assertTrue(control.uncertainOutcome)
    }

    @Test fun aPendingOwlPreviewDoesNotTriggerAnotherWrite() = runBlocking {
        replay(listOf(write), listOf(write)) {
            EtaToolResult("""{"status":"compiled_and_saved","diskStatus":"verified","launcherStatus":"pending"}""")
        }
        assertFalse(control.uncertainOutcome)
        assertTrue(results()[0].getBoolean("ok"))
        assertEquals("ALREADY_EXECUTED", results()[1].getString("code"))
        assertEquals(listOf("owl_write"), attempted)
    }

    @Test fun freshCallIdsAndReorderedNestedFieldsCannotDuplicateAWorkspaceEdit() {
        val original = JSONObject("""{"actions":[{"op":"create","params":{"Aa":"left","BB":"right"}}]}""")
        val reordered = JSONObject("""{"actions":[{"params":{"BB":"right","Aa":"left"},"op":"create"}]}""")
        val different = JSONObject("""{"actions":[{"params":{"BB":"left","Aa":"right"},"op":"create"}]}""")
        val guard = EtaToolLoopGuard()
        val tool = "workspace_change"
        guard.receipt(etaCallKey(tool, original), tool, JSONObject().put("ok", true))
        assertEquals("ALREADY_EXECUTED", guard.replayCode(etaCallKey(tool, reordered), tool))
        assertNull(guard.replayCode(etaCallKey(tool, different), tool))
    }

    @Test fun repeatedObservationsOfferAnAlternativeBeforeTheLoopGuardStops() = runBlocking {
        replay(*Array(7) { listOf(read) }) { EtaToolResult("same observation") }
        val hintAt = results().mapIndexedNotNull { index, result -> index.takeIf { result.has("hint") } }
        assertEquals(1, hintAt.size)
        assertTrue(hintAt.single() in 2..5)
        assertTrue(results().all { it.getBoolean("ok") })
    }
}
