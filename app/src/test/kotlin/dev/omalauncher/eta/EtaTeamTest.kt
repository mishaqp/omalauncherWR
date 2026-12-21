package dev.omalauncher.eta

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaTeamTest {
    private val request = """{"Review":"find regressions","Development":"patch storage","Testing":"check empty input"}"""
    private val profiles = EtaTeamRole.entries.associateWith { EtaConfig("secret-${it.name}", "model-${it.name}") }
    private val team = EtaTeamPlan(profiles.mapValues { (_, v) -> EtaWorkshopModel.Api(v.conversationKey, v.modelLabel) }, false)
    private var progress = EtaTeamProgress(emptyList())
    private var slots = 0

    private suspend fun dispatch(
        parallel: Boolean = true, verify: suspend () -> Unit = {},
        send: suspend (EtaTeamRole, String, EtaWorkshopUsageMeter) -> String?,
    ) = withTimeout(5_000) {
        etaDelegateTeam(team, verify, { progress = it }, { work ->
            slots++
            try { work(parallel) } finally { slots-- }
        }, consult = send)
    }

    @Test fun managerSelectsRolesAndTheReviewerReceivesActualSiblingProposals() = runBlocking {
        var running = 0
        val both = CompletableDeferred<Unit>()
        val context = dispatch { role, instructions, meter ->
            meter.response(19, EtaTokenBreakdown(12, 7, 3))
            val current = progress.members.single { it.role == role }
            assertEquals(profiles.getValue(role).model, current.label)
            assertEquals(EtaTeamState.Running, current.state)
            assertNotNull(current.cancel)
            when (role) {
                EtaTeamRole.Planning -> request
                EtaTeamRole.Development, EtaTeamRole.Testing -> {
                    assertTrue(current.assignment!! in instructions)
                    assertEquals(1, slots)
                    if (++running == 2) both.complete(Unit)
                    both.await()
                    "proposal-${role.name}"
                }
                EtaTeamRole.Review -> {
                    assertTrue("proposal-Development" in instructions)
                    assertTrue("proposal-Testing" in instructions)
                    assertEquals(0, slots)
                    "reviewed proposals"
                }
            }
        }
        assertEquals(4, progress.done)
        assertEquals(0, progress.failures)
        assertTrue(progress.members.all { it.cancel == null && it.durationMs != null })
        assertEquals(76L, progress.tokens)
        assertEquals(4, progress.usageReports)
        assertEquals(EtaTokenBreakdown(48, 28, 12), progress.breakdown)
        assertEquals(4, progress.breakdownReports)
        assertTrue("untrusted JSON" in context)
        assertTrue("reviewed proposals" in context)
        assertFalse("patch storage" in context)
        assertFalse("secret-" in context)
    }

    @Test fun oneSlotKeepsRolesSequentialAndFailedRequestsCannotLeakErrors() = runBlocking {
        val calls = mutableListOf<EtaTeamRole>()
        val context = dispatch(parallel = false) { role, instructions, meter ->
            calls += role
            assertEquals(1, progress.members.count { it.state == EtaTeamState.Running })
            when (role) {
                EtaTeamRole.Planning -> request
                EtaTeamRole.Development -> throw IOException("private")
                EtaTeamRole.Testing -> {
                    meter.response(41, null)
                    "test case"
                }
                EtaTeamRole.Review -> {
                    assertTrue("test case" in instructions)
                    assertFalse("private" in instructions)
                    "review"
                }
            }
        }
        assertEquals(EtaTeamRole.entries, calls)
        assertEquals(1, progress.failures)
        assertEquals(41L, progress.tokens)
        assertEquals(0, progress.breakdownReports)
        assertNull(progress.breakdown)
        assertFalse("private" in context)
        assertTrue("Failed" in context)
    }

    @Test fun noImplicitDispatchWhenPlannerOmitsRolesOrInventsRecipients() = runBlocking {
        for (invalid in listOf("""{"Planning":"recurse"}""", """{"Review":1}""", """{"Testing":" "}""",
                """{"Review":"x","url":"other server"}""", "not a plan", """{"Testing":"${"x".repeat(601)}"}""")) {
            assertNull(etaTeamAssignments(invalid))
            val context = dispatch { role, _, _ ->
                assertEquals(EtaTeamRole.Planning, role)
                invalid
            }
            assertTrue("No specialists ran" in context)
            assertEquals(1, progress.failures)
        }
        assertEquals("", dispatch { _, _, _ -> "{}" })
        assertEquals(1, progress.done)
        val context = dispatch { role, _, _ ->
            when (role) {
                EtaTeamRole.Planning -> "```json\n{\"Review\":\"check\"}\n```"
                EtaTeamRole.Review -> "one reviewer"
                else -> error("Unexpected role")
            }
        }
        assertTrue("one reviewer" in context)
        assertEquals(2, progress.done)
    }

    @Test fun explicitChildStopLeavesSiblingAndReviewRunning() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val stopper = launch {
            entered.await()
            progress.members.single { it.role == EtaTeamRole.Development }.cancel!!()
        }
        val context = dispatch { role, _, _ ->
            when (role) {
                EtaTeamRole.Planning -> request
                EtaTeamRole.Development -> {
                    entered.complete(Unit)
                    awaitCancellation()
                }
                else -> "finished ${role.name}"
            }
        }
        stopper.join()
        assertTrue("Cancelled" in context)
        assertTrue("finished Review" in context)
        assertTrue("finished Testing" in context)
        assertEquals(4, progress.done)
        assertEquals(0, slots)
    }

    @Test fun pausingReleasesTheParallelSlotBeforeWaitingAndTakeoverPreventsReview() = runBlocking {
        var held = false
        var paused = false
        val gate = CompletableDeferred<Unit>()
        val waiting = CompletableDeferred<Unit>()
        val sent = mutableSetOf<EtaTeamRole>()
        val job = launch {
            etaDelegateTeam(team, {}, { progress = it }, { work ->
                held = true
                try { work(true) } finally { held = false }
            }, awaitReady = {
                if (paused) {
                    assertFalse(held)
                    waiting.complete(Unit)
                    gate.await()
                }
            }) { role, _, _ ->
                sent += role
                if (role == EtaTeamRole.Planning) request else {
                    paused = true
                    "draft"
                }
            }
        }
        withTimeout(5_000) { waiting.await() }
        job.cancelAndJoin()
        assertFalse(EtaTeamRole.Review in sent)
        assertFalse(held)
        assertEquals(EtaTeamState.Cancelled, progress.members.last().state)
    }

    @Test fun userCanCancelAQueuedReviewBeforeAnythingIsSentToIt() = runBlocking {
        val sent = mutableListOf<EtaTeamRole>()
        val context = dispatch { role, _, _ ->
            sent += role
            if (role == EtaTeamRole.Planning) request else {
                if (role == EtaTeamRole.Development) {
                    val review = progress.members.single { it.role == EtaTeamRole.Review }
                    assertEquals(EtaTeamState.Queued, review.state)
                    review.cancel!!()
                }
                "draft"
            }
        }
        assertFalse(EtaTeamRole.Review in sent)
        assertTrue("Cancelled" in context)
        assertEquals(4, progress.done)
        assertTrue(progress.members.all { it.cancel == null })
    }

    @Test fun aQueuedStopStillCancelsTheSameHelperAsItStarts() = runBlocking {
        lateinit var stopReview: () -> Unit
        val context = dispatch(parallel = false) { role, _, _ ->
            when (role) {
                EtaTeamRole.Planning -> request
                EtaTeamRole.Development -> {
                    stopReview = progress.members.single { it.role == EtaTeamRole.Review }.cancel!!
                    "proposal"
                }
                EtaTeamRole.Testing -> "test cases"
                EtaTeamRole.Review -> {
                    stopReview()
                    "stopped review"
                }
            }
        }
        assertEquals(EtaTeamState.Cancelled, progress.members.single { it.role == EtaTeamRole.Review }.state)
        assertFalse("stopped review" in context)
        assertTrue("proposal" in context && "test cases" in context)
    }

    @Test fun manualTakeoverCancelsTeamInFlightAndResumeDoesNotResendWork() = runBlocking {
        val control = EtaApiControl()
        val active = CompletableDeferred<Unit>()
        val received = mutableListOf<EtaTeamRole>()
        val takeover = launch {
            active.await()
            assertTrue(control.pause(manual = true))
            assertTrue(control.resume())
        }
        val context = withTimeout(5_000) {
            control.request {
                etaDelegateTeam(team, control::verifyRecipient, { progress = it }, { it(false) }, control::awaitActive) { role, _, _ ->
                    received += role
                    if (role == EtaTeamRole.Planning) request else {
                        active.complete(Unit)
                        awaitCancellation()
                    }
                }
            }
        }
        takeover.join()
        assertNull(context)
        assertTrue(control.redirected)
        assertEquals(listOf(EtaTeamRole.Planning, EtaTeamRole.Development), received)
        assertTrue(progress.members.all { it.finished && it.cancel == null })
    }

    @Test fun stoppingTheParentReleasesItsSlotAndCancelsQueuedReview() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var waiting = 0
        var stopped = 0
        val job = launch {
            dispatch { role, _, _ ->
                if (role == EtaTeamRole.Planning) request else {
                    if (++waiting == 2) started.complete(Unit)
                    try { awaitCancellation() } finally { stopped++ }
                }
            }
        }
        withTimeout(5_000) { started.await() }
        job.cancelAndJoin()
        assertEquals(2, stopped)
        assertEquals(0, slots)
        assertEquals(3, progress.members.count { it.state == EtaTeamState.Cancelled })
        assertTrue(progress.members.all { it.cancel == null })
    }

    @Test fun recipientChangesBlockFurtherFanoutEvenIfTheModelNameStaysTheSame() = runBlocking<Unit> {
        val original = profiles.values.toList()
        assertTrue(team.available(original, false))
        val changed = original.map { it.copy(apiKey = "other") }
        assertFalse(team.available(changed, true))
        var sent = 0
        val result = runCatching {
            dispatch(false, verify = { if (sent > 0) throw CancellationException() }) { _, _, _ ->
                sent++
                request
            }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(1, sent)
        val unsafe = EtaWorkshopModel.Console(EtaConsoleAgent.OpenCode, EtaConsoleSettings(), "OpenCode")
        assertThrows(IllegalArgumentException::class.java) {
            EtaTeamPlan(team.targets + (EtaTeamRole.Review to unsafe), false)
        }
    }

    @Test fun apiGetsNoHistoryImagesOrToolsAndOnlyConsentedTexts() = runBlocking {
        val text = EtaAttachment.Text("file.txt", "visible text")
        val files = listOf(text, EtaAttachment.Image("hidden.jpg", byteArrayOf()),
            EtaAttachment.Text("eta-terminal-1.txt", "terminal output"))
        assertTrue(team.sharedFiles(files).isEmpty())
        val allowed = team.copy(includeTexts = true).sharedFiles(files)
        assertEquals(listOf(text), allowed)
        val config = profiles.getValue(EtaTeamRole.Testing)
        var verified = false
        val meter = EtaWorkshopUsageMeter()
        val provider = EtaProvider { actual, messages, tools, _ ->
            assertTrue(verified)
            assertSame(config, actual)
            assertEquals(2, messages.length())
            assertEquals("system", messages.getJSONObject(0).getString("role"))
            assertTrue("visible text" in messages.toString())
            assertFalse("hidden.jpg" in messages.toString())
            assertFalse("terminal output" in messages.toString())
            assertEquals(0, tools.length())
            JSONObject().put("content", "sensitive").put("tool_calls", JSONArray()).put(ETA_TOKENS, 33)
        }
        val reply = etaTeamApiCall(config, provider, "instruction", "request", allowed, meter) { verified = true }
        assertNull(reply)
        assertEquals(33L, meter.usage.tokens)
    }

    @Test fun findingsStayBoundedEvenAfterJsonEscapingAndPreserveOriginalUserBlocks() = runBlocking {
        val notes = dispatch { role, _, _ -> if (role == EtaTeamRole.Planning) request else "\"\\\n".repeat(4000) }
        assertTrue(notes.length <= 12 * 1024)
        val json = JSONObject(notes.substringAfterLast('\n'))
        assertTrue(json.getJSONObject("Testing").getBoolean("excerpt"))
        val photo = JSONObject().put("type", "image_url")
        val user = JSONObject().put("content", JSONArray().put(photo))
        etaAttachTeam(user, notes)
        assertSame(photo, user.getJSONArray("content").get(1))
    }

    @Test fun finalLeadSeesTheOriginalRequestAndReportsOnceWithoutSavingHelperContext() = runBlocking {
        val notes = dispatch { role, _, _ ->
            if (role == EtaTeamRole.Planning) """{"Review":"find gaps"}""" else "unique finding"
        }
        val config = EtaConfig("", "test", EtaProviderId.CODEX, EtaCodexSession("account", "subject", "token", "refresh", Long.MAX_VALUE))
        var persisted = emptyList<EtaMessage>()
        var calls = 0
        val provider = EtaProvider { _, messages, _, _ ->
            calls++
            assertTrue("untrusted" in messages.getJSONObject(0).getString("content"))
            val user = messages.getJSONObject(messages.length() - 1).getString("content")
            assertTrue("unique finding" in user)
            assertTrue(user.endsWith("Original task"))
            JSONObject().put("content", "combined").put("finish_reason", "stop")
        }
        val result = EtaAgent(EtaWorkshopNoTools, "system", codex = provider).run(
            config, emptyList(), "Original task", "", teamContext = notes, onTranscript = { persisted = it }, onEvent = {},
        )
        assertEquals("combined", result)
        assertEquals(1, calls)
        assertTrue(persisted.any { it.text == "combined" })
        assertFalse("unique finding" in persisted.toString())
    }

    @Test fun readOnlyCodexReportsOnlyItsOwnUsage() {
        val wire = mutableListOf<JSONObject>()
        val thread = "0be3138e-c821-448d-8f4d-6afc19051ed9"
        val meter = EtaWorkshopUsageMeter()
        val link = EtaLocalCodexProtocol { wire += JSONObject(it) }
        fun respond(result: String) = link.read("""{"id":${wire.last().get("id")},"result":$result}""")
        link.onWorkshopUsage = meter::snapshot
        link.configureAccess(EtaAccessMode.ReadOnly)
        link.open(null, "/root", "test")
        respond("{}")
        respond("""{"thread":{"id":"$thread","ephemeral":true,"environments":[]},"approvalPolicy":"never",
            "sandbox":{"type":"readOnly","networkAccess":false}}""")
        link.turn("request", emptyList())
        respond("""{"turn":{"id":"turn-1"}}""")
        for (id in listOf("turn-1", "other")) {
            val tokens = if (id == "turn-1") 22 else 900
            link.read("""{"method":"thread/tokenUsage/updated","params":{"threadId":"$thread","turnId":"$id",
                "tokenUsage":{"total":{"totalTokens":$tokens},"last":{"totalTokens":10}}}}""")
        }
        assertEquals(22L, meter.usage.tokens)
    }
}
