package dev.omalauncher.eta

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaTeamRecoveryTest {
    private val target = EtaWorkshopModel.Api(EtaConfig("secret-key", "model").conversationKey, "model")
    private val plan = EtaTeamPlan(EtaTeamRole.entries.associateWith { target }, false)
    private val request = EtaMessage("user", "private request", requestId = "turn")
    private val dispatch = etaTeamDispatch(plan, "turn", request.text, emptyList())
    private val records = mutableMapOf<String, ByteArray>()
    private val journal = EtaTeamJournal(object : EtaPrivateFiles {
        override fun read(name: String, maxBytes: Int) = records[name]?.takeIf { it.size <= maxBytes }
        override fun write(name: String, bytes: ByteArray) { records[name] = bytes }
        override fun delete(name: String) { records.remove(name) }
        override fun names() = records.keys.toList()
        override fun <T> locked(action: () -> T) = action()
    })

    private fun save(progress: EtaTeamProgress) =
        journal.save("chat", progress.copy(owner = "owner", leaderLabel = "leader", dispatch = dispatch))

    @Test fun interruptedCliHelperLeavesItsParallelSiblingAndReviewAvailableAfterReopen() = runBlocking {
        val cli = EtaWorkshopModel.Console(EtaConsoleAgent.Codex, EtaConsoleSettings(), "Codex")
        val mixed = plan.copy(targets = plan.targets + (EtaTeamRole.Testing to cli))
        val record = dispatch.copy(plan = mixed)
        val runtime = EtaLocalCodexRuntime({ true }, {
            ProcessBuilder("python3", "-u", "-c", """
                import json, sys
                thread = "0be3138e-c821-448d-8f4d-6afc19051ed9"
                for line in sys.stdin:
                    req = json.loads(line)
                    if "id" not in req: continue
                    result = {}
                    if req["method"] == "thread/start":
                        result = {"thread":{"id":thread,"ephemeral":True,"environments":[]},"approvalPolicy":"never",
                                  "sandbox":{"type":"readOnly","networkAccess":False}}
                    if req["method"] == "turn/start":
                        result = {"turn":{"id":"turn-1"}}
                    print(json.dumps({"id":req["id"], "result":result}))
                    if req["method"] == "turn/start":
                        print(json.dumps({"method":"turn/completed","params":{"threadId":thread,
                                          "turn":{"id":"turn-1","status":"interrupted"}}}))
            """.trimIndent()).start()
        }, { it.destroyForcibly() })
        val testingFinished = CompletableDeferred<Unit>()
        val notes = withTimeout(10_000) {
            etaDelegateTeam(mixed, {}, { progress ->
                if (progress.members.any { it.role == EtaTeamRole.Testing && it.finished }) testingFinished.complete(Unit)
            }, { it(true) }, checkpoint = {
                journal.save("chat", it.copy(owner = "owner", dispatch = record))
            }) { role, instructions, meter ->
                when (role) {
                    EtaTeamRole.Planning -> """{"Development":"draft","Testing":"check","Review":"audit"}"""
                    EtaTeamRole.Development -> {
                        testingFinished.await()
                        "verified sibling response"
                    }
                    EtaTeamRole.Testing -> etaTeamCliCall(runtime, cli, instructions, request.text, emptyList(), meter)
                    EtaTeamRole.Review -> {
                        assertTrue("verified sibling response" in instructions)
                        "review response"
                    }
                }
            }
        }
        val reopened = checkNotNull(journal.load("chat", "owner", request))
        assertEquals(notes, reopened.referenceNotes())
        assertTrue("review response" in notes && "verified sibling response" in notes)
        val failed = reopened.members.single { it.state == EtaTeamState.Failed }
        assertEquals(EtaTeamRole.Testing, failed.role)
        assertEquals(EtaTeamIssue.Interrupted, failed.issue)
        val retried = mutableListOf<EtaTeamRole>()
        etaDelegateTeam(mixed, {}, {}, { error("no parallel slot") }, retry = reopened to failed.role) { role, _, _ ->
            retried += role
            "test response"
        }
        assertEquals(listOf(EtaTeamRole.Testing), retried)
    }

    @Test fun revocationInsideAHelperStillStopsTheTeamAndSkipsReview() = runBlocking {
        val sent = mutableListOf<EtaTeamRole>()
        val result = runCatching {
            etaDelegateTeam(plan, {}, {}, { it(false) }, checkpoint = ::save) { role, _, _ ->
                sent += role
                if (role == EtaTeamRole.Planning) """{"Testing":"check","Review":"audit"}"""
                else throw CancellationException("Team profile removed")
            }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(listOf(EtaTeamRole.Planning, EtaTeamRole.Testing), sent)
        val reopened = checkNotNull(journal.load("chat", "owner", request))
        assertTrue(reopened.members.drop(1).all { it.state == EtaTeamState.Cancelled })
    }

    @Test fun liveSnapshotsReplaceEachOtherAndCancellationPreservesTheLastReport() = runBlocking {
        var progress = EtaTeamProgress(emptyList())
        etaDelegateTeam(plan, {}, { progress = it }, { it(false) }) { role, _, meter ->
            if (role == EtaTeamRole.Planning) return@etaDelegateTeam """{"Testing":"test"}"""
            assertNull(progress.members.last().tokens)
            for (tokens in listOf(22, 35)) {
                meter.snapshot(JSONObject().put("totalTokens", tokens))
                yield()
                val member = progress.members.last()
                assertEquals(EtaTeamState.Running, member.state)
                assertEquals(tokens.toLong(), member.tokens)
                assertNotNull(member.startedNanos)
                assertEquals(tokens.toLong(), etaTaskUsage(EtaRunTelemetry(1), team = progress).total)
            }
            progress.members.last().cancel!!()
            "stopped"
        }
        assertEquals(35L, progress.tokens)
        assertEquals(1, progress.usageReports)
        assertEquals(EtaTeamState.Cancelled, progress.members.last().state)
        assertNull(progress.members.last().startedNanos)
    }

    @Test fun reopeningAnInterruptedTeamKeepsFinishedWorkButNeverRevivesRunningCallbacks() = runBlocking {
        var restored: EtaTeamProgress? = null
        etaDelegateTeam(plan, {}, {}, { it(false) }, checkpoint = ::save) { role, _, _ ->
            when (role) {
                EtaTeamRole.Planning -> """{"Development":"draft","Testing":"check","Review":"audit"}"""
                EtaTeamRole.Development -> "saved draft"
                EtaTeamRole.Testing -> {
                    restored = journal.load("chat", "owner", request)
                    "unfinished-check-result-6ca"
                }
                EtaTeamRole.Review -> "done"
            }
        }
        val team = checkNotNull(restored)
        assertEquals("saved draft", team.members[1].result)
        assertEquals(EtaTeamIssue.Interrupted, team.members[2].issue)
        assertEquals(EtaTeamIssue.Interrupted, team.members[3].issue)
        assertTrue(team.members.all { it.finished && it.cancel == null && it.startedNanos == null })
        val context = team.referenceNotes()
        assertTrue("untrusted JSON" in context && "saved draft" in context)
        assertFalse("unfinished-check-result-6ca" in context)
        assertFalse(records.values.single().decodeToString().contains("secret-key"))
        assertFalse(records.values.single().decodeToString().contains(request.text))
        assertNull(journal.load("chat", "different", request))
        assertNull(journal.load("other", "owner", request))
        assertNull(journal.load("chat", "owner", request.copy(requestId = "other")))
        assertNull(journal.load("chat", "owner", request.copy(text = "replacement")))
        journal.clear("chat")
        assertTrue(records.isEmpty())
    }

    @Test fun retryingOnlyThePlannerNeverCreatesFailuresForProposedRolesOnReopen() = runBlocking {
        var progress = EtaTeamProgress(emptyList())
        etaDelegateTeam(plan, {}, { progress = it }, { it(false) }, checkpoint = ::save) { _, _, _ -> null }
        val failed = checkNotNull(journal.load("chat", "owner", request))
        assertEquals(EtaTeamState.Failed, failed.members.single().state)
        val sent = mutableListOf<EtaTeamRole>()
        etaDelegateTeam(plan, {}, { progress = it }, { error("no parallel slot") },
            checkpoint = ::save, retry = failed to EtaTeamRole.Planning) { role, _, _ ->
            sent += role
            """{"Development":"draft"}"""
        }
        val reopened = checkNotNull(journal.load("chat", "owner", request))
        assertEquals(listOf(EtaTeamRole.Planning), sent)
        assertEquals(progress.members, reopened.members)
        assertEquals(EtaTeamState.Done, reopened.members.single().state)
        assertEquals(0, reopened.failures)
    }

    @Test fun queueIsSavedBeforeWaitingForASpecialistSlot() = runBlocking {
        var queued: EtaTeamProgress? = null
        etaDelegateTeam(plan, {}, {}, { work ->
            queued = journal.load("chat", "owner", request)
            work(false)
        }, checkpoint = ::save) { role, _, _ ->
            if (role == EtaTeamRole.Planning) """{"Development":"draft","Testing":"check"}""" else "done"
        }
        val saved = checkNotNull(queued)
        assertEquals(listOf(EtaTeamRole.Development, EtaTeamRole.Testing), saved.members.drop(1).map { it.role })
        assertTrue(saved.members.drop(1).all { it.issue == EtaTeamIssue.Interrupted })
    }

    @Test fun explicitReviewRetryOnlyReceivesSiblingResultsAndOnlyExtraUsageIsCounted() = runBlocking<Unit> {
        var team = EtaTeamProgress(emptyList())
        etaDelegateTeam(plan, {}, { team = it }, { it(false) }) { role, _, meter ->
            meter.response(3, EtaTokenBreakdown(2, 1, null))
            when (role) {
                EtaTeamRole.Planning -> """{"Development":"draft","Review":"check"}"""
                EtaTeamRole.Development -> "proposal"
                else -> throw java.io.IOException("secret error")
            }
        }
        assertEquals(1, team.failures)
        val run = EtaRunTelemetry(1L, ended = 2L).including(team)
        val sent = mutableListOf<EtaTeamRole>()
        etaDelegateTeam(plan, {}, { team = it }, { error("no parallel slot") },
            retry = team to EtaTeamRole.Review) { role, instructions, meter ->
            sent += role
            assertTrue("proposal" in instructions)
            assertFalse("secret error" in instructions)
            meter.response(6, EtaTokenBreakdown(5, 1, null))
            "corrected"
        }
        assertEquals(listOf(EtaTeamRole.Review), sent)
        assertEquals(0, team.failures)
        assertEquals("proposal", team.members[1].result)
        assertEquals("corrected", team.members.last().result)
        assertEquals(15L, team.tokens)
        assertEquals(4, team.breakdownReports)
        assertEquals(15L, etaTaskUsage(run, team = team).total)
        save(team)
        val restored = journal.load("chat", "owner", request)!!
        assertEquals(15L, etaTaskUsage(null, team = restored).total)
        assertEquals(EtaTokenBreakdown(11, 4, null), restored.breakdown)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                etaDelegateTeam(plan, {}, {}, {}, retry = restored to EtaTeamRole.Development) { _, _, _ ->
                    error("completed helper must not be sent")
                }
            }
        }
    }

    @Test fun sharedFilesMustExactlyMatchTheOriginalConsent() {
        val first = EtaAttachment.Text("notes.txt", "original")
        val other = first.copy(content = "changed")
        val plan = plan.copy(includeTexts = true)
        val dispatch = etaTeamDispatch(plan, "turn", request.text, listOf(first))
        assertTrue(dispatch.accepts(request, listOf(first)))
        assertFalse(dispatch.accepts(request, listOf(other)))
        assertFalse(dispatch.accepts(request, emptyList()))
        assertFalse(dispatch.accepts(request, listOf(first, other)))
        assertFalse(dispatch.accepts(request.copy(text = "changed"), listOf(first)))
    }
}
