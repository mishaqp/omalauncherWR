package dev.omalauncher.eta

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaCodexRecoveryTest {
    private val saved = "1737e80a-7285-49c7-aec9-485abc5adff1"
    private val fresh = "55555555-2222-4333-8444-555555555555"

    @Test fun onlyConfirmedMissingThreadsGetLocalHistoryAndPermissionToRebind() = runBlocking {
        val window = etaContextWindow(listOf(
            EtaMessage("user", "Before compaction"),
            EtaMessage(ETA_CONTEXT_BRIEF_ROLE, "Saved brief"),
            EtaMessage("user", "Design a widget", attachmentNames = listOf("private-key.png")),
            EtaMessage("assistant", "Saved 91-hello.owl", providerMessage = "raw reply"),
            EtaMessage("user", "Keep older pages", liveClarification = true),
            EtaMessage("activity", "", journal = listOf(EtaToolCard("write", EtaToolStatus.Done, "private output"))),
        ))
        val home = etaExtraTurnContext(window.brief, "Memory", null)
        val timing = EtaLocalRunTiming(EtaCodexProgress())
        val changed = mutableListOf<String>()
        val wire = mutableListOf<JSONObject>()
        var attempts = 0
        val answer = etaRunWithCodexRecovery(EtaLocalChat(saved), false, window, home, { it.replace("private-key", "redacted") },
            onEvent = { event, replaced ->
                timing.record(event, 100L)
                if (replaced != null) {
                    assertEquals(EtaLocalCodexEvent.Ready(fresh), event)
                    changed.add(replaced)
                }
            }) { resume, context, emit ->
            val protocol = EtaLocalCodexProtocol { wire.add(JSONObject(it)) }
            fun respond(result: JSONObject) = protocol.read(JSONObject().put("id", wire.last().get("id"))
                .put("result", result).toString())
            protocol.open(resume, "/root", "instructions")
            respond(JSONObject())
            if (++attempts == 1) {
                assertEquals(saved, resume)
                assertEquals(home, context)
                val error = JSONObject().put("message", "no rollout found for thread id $saved")
                val failed = protocol.read(JSONObject().put("id", wire.last().get("id")).put("error", error).toString())
                    .single() as EtaLocalCodexEvent.Failed
                emit(failed)
                throw EtaLocalCodexFailure(failed.reason, failed.issue)
            }
            assertNull(resume)
            assertEquals("instructions", wire.last().getJSONObject("params").getString("developerInstructions"))
            emit(respond(JSONObject().put("thread", JSONObject().put("id", fresh))).single())
            protocol.configuredTurn("Continue", emptyList(), EtaConsoleSettings(), null, context)
            emit(EtaLocalCodexEvent.Text("done"))
            "done"
        }
        assertEquals("done", answer)
        assertEquals(2, attempts)
        assertEquals(listOf(saved), changed)
        assertEquals(1, timing.retryCount)
        assertEquals(EtaDiagnosticsIssue.Resume, timing.retryIssue)
        assertEquals(100L, timing.firstReply)
        val input = wire.single { it.getString("method") == "turn/start" }.getJSONObject("params").getJSONArray("input")
        assertEquals("Continue", input.getJSONObject(0).getString("text"))
        val data = input.getJSONObject(1).getString("text")
        for (included in listOf("Saved brief", "Memory", "Design a widget", "91-hello.owl", "Keep older pages", "redacted.png")) {
            assertTrue(included, included in data)
        }
        for (excluded in listOf("Before compaction", "private-key", "private output", "raw reply")) assertFalse(excluded in data)
    }

    @Test fun recoveryExcerptsNeverDisplaceCurrentInstructionsOrClarifications() {
        val history = etaContextWindow(List(8) { EtaMessage("assistant", "a".repeat(1500)) })
        val home = "x".repeat(ETA_LOCAL_INSTRUCTIONS_LIMIT - 2400) + "Keep the old pages."
        val merged = recoveredChatContext(history, home) { it }
        assertTrue(merged.length <= ETA_LOCAL_INSTRUCTIONS_LIMIT)
        assertTrue(merged.endsWith(home))
        assertTrue(merged.contains("a".repeat(1500)))
        val full = home.padStart(ETA_LOCAL_INSTRUCTIONS_LIMIT)
        assertEquals(full, recoveredChatContext(history, full) { it })
    }

    @Test fun temporaryStartupFailureRetriesOnlyOnceWithoutChangingSessionOrAddingHistory() = runBlocking {
        for (reason in listOf("process_exited", "io_failed", "write_failed", "resume_failed")) {
            var attempts = 0
            val issue = EtaDiagnosticsIssue.Network.takeIf { reason == "resume_failed" }
            val events = mutableListOf<EtaLocalCodexEvent>()
            val error = runCatching {
                etaRunWithCodexRecovery(EtaLocalChat(saved), false, etaContextWindow(emptyList()), "home", { error("unused") },
                    onEvent = { event, previous -> assertNull(previous); events.add(event) }) { resume, context, emit ->
                    attempts++
                    assertEquals(saved, resume)
                    assertEquals("home", context)
                    if (issue != null) emit(EtaLocalCodexEvent.Failed(reason, issue))
                    throw EtaLocalCodexFailure(reason, issue)
                }
            }.exceptionOrNull()
            assertEquals(reason, (error as EtaLocalCodexFailure).reason)
            assertEquals(2, attempts)
            assertEquals(1, events.count { it is EtaLocalCodexEvent.TurnRetry })
            assertEquals(if (issue == null) 0 else 1, events.count { it is EtaLocalCodexEvent.Failed })
        }
    }

    @Test fun noRetryOnceATurnCouldHaveBeenQueuedOrWhenTheFailureIsAmbiguous() = runBlocking {
        suspend fun once(failure: Exception, before: EtaLocalCodexEvent? = null, local: EtaLocalChat = EtaLocalChat(saved),
            visual: Boolean = false) {
            var attempts = 0
            val error = runCatching {
                etaRunWithCodexRecovery(local, visual, etaContextWindow(emptyList()), null, { it }, { _, _ -> }) { _, _, emit ->
                    attempts++
                    before?.let { emit(it) }
                    throw failure
                }
            }.exceptionOrNull()
            assertSame(failure, error)
            assertEquals(1, attempts)
        }
        for (event in listOf(EtaLocalCodexEvent.Ready(saved), EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted)) {
            once(EtaLocalCodexFailure("write_failed"), event)
            once(EtaLocalCodexFailure("thread_missing"), event)
        }
        for (reason in listOf("resume_failed", "permission_unavailable", "authentication_required", "thread_busy",
            "turn_failed", "startup_timeout", "stop_unconfirmed")) once(EtaLocalCodexFailure(reason))
        once(EtaLocalCodexFailure("thread_missing"))
        once(EtaLocalCodexFailure("thread_missing"), EtaLocalCodexEvent.Failed("thread_missing"), EtaLocalChat())
        once(EtaLocalCodexFailure("thread_missing", EtaDiagnosticsIssue.Permission))
        once(EtaLocalCodexFailure("io_failed"), local = EtaLocalChat(agent = EtaConsoleAgent.Qwen))
        once(EtaLocalCodexFailure("io_failed"), visual = true)
        once(CancellationException())
    }
}
