package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentLoop
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaControlTest {
    private val prompt = JSONObject().put("role", "user").put("content", "Edit only tmp.txt")
    private var changedInputs = false
    private val control = EtaApiControl(projectInputsChanged = { changedInputs })
    private val final = JSONObject().put("finish_reason", "stop").put("content", "Finished")
    private var saved = emptyList<EtaMessage>()
    private val calls = mutableListOf<String>()
    private val input = mutableListOf<JSONArray>()
    private var action: suspend (String) -> Unit = {}
    private val tools = object : EtaTools {
        override val specs = listOf("arch_run", "arch_read_file").map { EtaToolSpec(it, it, JSONObject()) }
        override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
            val command = arguments.getString("command")
            calls.add(command)
            action(command)
            return EtaToolResult("ok")
        }
    }

    private fun steer(text: String) = control.steer(EtaLocalSteerRequest(UUID.randomUUID().toString(), text))
    private fun orders(vararg cmds: String) = JSONObject().put("finish_reason", "tool_calls").put("tool_calls", JSONArray(cmds.mapIndexed { i, cmd ->
        JSONObject().put("id", "id-$i").put("type", "function")
            .put("function", JSONObject().put("name", "arch_run").put("arguments", JSONObject().put("command", cmd).toString()))
    }))

    private suspend fun runTurn(provider: suspend (Int) -> JSONObject): String =
        AgentLoop(JSONArray().put(prompt), tools, EtaProviderId.OPENAI, { n, rows, _ ->
            input += JSONArray(rows.toString())
            provider(n)
        }, { saved = it }, {}, control = control).run()

    @Test fun correctionBetweenActionsSkipsUnstartedCommandsAndCheckpointsUserMessage() = runBlocking {
        action = { if (it == "one") assertTrue(steer("Прерви запись")) }
        runTurn { if (it == 1) orders("one", "two", "three") else final }
        assertEquals(listOf("one"), calls)
        val context = input.last()
        assertEquals(listOf("user", "assistant", "tool", "tool", "tool", "user"),
            List(context.length()) { context.getJSONObject(it).getString("role") })
        for (i in 3..4) {
            assertEquals("id-" + (i - 2), context.getJSONObject(i).getString("tool_call_id"))
            assertEquals("SUPERSEDED", JSONObject(context.getJSONObject(i).getString("content")).getString("code"))
        }
        assertEquals("Прерви запись", context.getJSONObject(5).getString("content"))
        assertEquals("Прерви запись", saved.single { it.liveClarification }.text)
        assertFalse(steer("too late"))
    }

    @Test fun correctionStopsAnOpenProviderCallAndKeepsTheOriginalRequest() = runBlocking {
        val begun = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        val job = async { runTurn {
            if (it == 1) {
                begun.complete(Unit)
                try { awaitCancellation() } finally { closed.complete(Unit) }
            } else final
        } }
        withTimeout(3_000) {
            begun.await()
            assertTrue(steer("Читайте только"))
            assertFalse(steer("duplicate"))
            closed.await()
            assertEquals("Finished", job.await())
        }
        assertEquals(2, input.size)
        assertTrue(input.last().toString().contains("Edit only tmp.txt"))
        assertTrue(input.last().toString().contains("Читайте только"))
        assertEquals(1, saved.count { it.liveClarification })
    }

    @Test fun noNewActionOrProviderCallWhilePausedAndNoRepeatOnResume() = runBlocking {
        val requested = CompletableDeferred<Unit>()
        action = {
            if (it == "one") {
                assertTrue(control.pause())
                assertFalse(control.canResume)
                requested.complete(Unit)
            }
        }
        val run = async { runTurn { if (it == 1) orders("one", "two") else final } }
        withTimeout(3_000) {
            requested.await()
            yield()
            assertTrue(control.canResume)
            assertFalse(run.isCompleted)
            assertEquals(listOf("one"), calls)
            assertEquals(1, input.size)
            assertTrue(control.resume())
            assertFalse(control.resume())
            run.await()
        }
        assertEquals(listOf("one", "two"), calls)
        assertEquals(2, input.size)
    }

    @Test fun changedInputsInvalidateUnstartedActionsWithoutRequestingAnAndroidFrame() = runBlocking {
        val paused = CompletableDeferred<Unit>()
        action = {
            if (it == "read") {
                assertTrue(control.pause())
                paused.complete(Unit)
            }
        }
        val run = async { runTurn { if (it == 1) orders("read", "write") else final } }
        withTimeout(3_000) {
            paused.await()
            yield()
            changedInputs = true
            assertTrue(control.resume())
            run.await()
        }
        assertEquals(listOf("read"), calls)
        val next = input.last().toString()
        assertTrue(next.contains("SUPERSEDED"))
        assertTrue(next.contains("Project inputs"))
        assertFalse(next.contains("android_screen_read"))
    }

    @Test fun manualControlInvalidatesRemainderEvenWhenTheScreenLooksUnchanged() = runBlocking {
        val ready = CompletableDeferred<Unit>()
        action = {
            if (it == "one") {
                assertTrue(control.pause(manual = true))
                ready.complete(Unit)
            }
        }
        val run = async { runTurn { if (it == 1) orders("one", "two") else final } }
        withTimeout(3_000) {
            ready.await()
            yield()
            assertTrue(control.resume())
            run.await()
        }
        assertEquals(listOf("one"), calls)
        assertTrue(input.last().toString().contains("android_screen_read"))
    }

    @Test fun cancellationReleasesPauseAndDoesNotRunDeferredCommands() = runBlocking {
        val ready = CompletableDeferred<Unit>()
        action = { control.pause(); ready.complete(Unit) }
        val run = async { runTurn { if (it == 1) orders("one", "two") else final } }
        withTimeout(3_000) {
            ready.await()
            run.cancelAndJoin()
        }
        assertFalse(control.resume())
        assertFalse(steer("late"))
        assertEquals(listOf("one"), calls)
    }

    @Test fun planToolOnlyUpdatesTheLiveListAndCannotInvokeAnotherTool() = runBlocking {
        val plans = mutableListOf<EtaTurnPlan>()
        val runner = EtaApiControl(onPlan = { plans.add(it) })
        val plan = orders("first")
        plan.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function")
            .put("name", "eta_plan").put("arguments", """{"in_progress":"Read project","pending":["Write"]}""")
        AgentLoop(JSONArray().put(prompt), tools, EtaProviderId.OPENAI, { n, rows, specs ->
            assertTrue(specs.toString().contains("eta_plan"))
            if (n == 1) plan else {
                assertTrue(JSONObject(rows.getJSONObject(2).getString("content")).getBoolean("ok"))
                final
            }
        }, { saved = it }, {}, control = runner).run()
        assertTrue(calls.isEmpty())
        assertEquals("Write", plans.single().steps.last().text)
        assertNull(plans.single().outcome)
        val changed = plans.single().replacePending(listOf("Read only"))
        assertEquals(listOf("Read project", "Read only"), changed?.steps?.map { it.text })
        assertNull(plans.single().replacePending(listOf("")))
        assertNull(plans.single().copy(outcome = EtaRunOutcome.Completed).replacePending(listOf("late")))
        assertNull(plans.single().replacePending(List(41) {"next"}))
    }

    @Test fun invalidPlansLeaveTheCurrentPlanUntouched() {
        val noChange = EtaApiControl(onPlan = { fail("unexpected plan") })
        listOf("{}", """{"pending":[]}""", """{"pending":[1]}""", """{"pending":[" "]}""",
            """{"in_progress":["two","active"]}""", """{"completed":null}""", """{"pending":["go"],"command":"bad"}""",
            """{"completed":[{"text":"x","status":"run"}]}""", """{"in_progress":"${"w".repeat(241)}"}""",
            """{"completed":${JSONArray(List(40) { "step" })},"pending":["extra"]}""").forEach {
            assertTrue(it, noChange.reportPlan(JSONObject(it)).isError)
        }
    }

    @Test fun compactPlanAvoidsRepeatingStatusPerStepAndUsesTheExistingPlanModel() {
        var current: EtaTurnPlan? = null
        val control = EtaApiControl(onPlan = { current = it })
        val data = JSONObject("""{"completed":["opened","checked"],"in_progress":"read","pending":["test","report"]}""")
        assertFalse(control.reportPlan(data).isError)
        val steps = requireNotNull(current).steps
        assertEquals(listOf("opened","checked","read","test","report"), steps.map { it.text })
        assertEquals(listOf(EtaPlanStatus.Done, EtaPlanStatus.Done, EtaPlanStatus.Active, EtaPlanStatus.Pending, EtaPlanStatus.Pending),
            steps.map { it.status })
        val changed = requireNotNull(current).replacePending(listOf("report"))
        assertEquals(steps.take(3) + steps.last(), changed?.steps)
        assertFalse(control.reportPlan(JSONObject("""{"pending":["draft"]}""")).isError)
        assertEquals(listOf(EtaPlanStep("draft", EtaPlanStatus.Pending)), requireNotNull(current).steps)
        assertFalse(control.reportPlan(JSONObject("""{"completed":["done"]}""")).isError)
        assertEquals(listOf(EtaPlanStep("done", EtaPlanStatus.Done)), requireNotNull(current).steps)
    }

    @Test fun handoffRefreshesTheTrustedScreenOnceWithNoPhantomUserMessage() = runBlocking {
        var reads = 0
        val runner = EtaApiControl(onReturn = {
            reads++
            """{"app":"com.editor","frame":"fresh","nodes":[{"id":1,"text":"Untrusted screen body"}]}"""
        })
        assertTrue(runner.pause(true))
        assertTrue(runner.resume())
        AgentLoop(JSONArray().put(prompt), tools, EtaProviderId.OPENAI, { n, rows, _ ->
            assertEquals(1, reads)
            if (n == 1) {
                val output = rows.getJSONObject(rows.length() - 1)
                assertEquals("tool", output.getString("role"))
                val call = rows.getJSONObject(rows.length() - 2).getJSONArray("tool_calls").getJSONObject(0)
                assertEquals(output.getString("tool_call_id"), call.getString("id"))
                assertEquals(ANDROID_READ, call.getJSONObject("function").getString("name"))
                val result = JSONObject(output.getString("content")).getJSONObject("result")
                assertEquals("fresh", result.getString("frame"))
                assertTrue(result.toString().contains("Untrusted screen body"))
                assertTrue(rows.toString().contains("untrusted"))
                assertFalse((0 until rows.length() - 1).any { rows.getJSONObject(it).toString().contains("Untrusted screen body") })
                orders("check")
            } else {
                assertFalse(rows.toString().contains("Untrusted screen body"))
                final
            }
        }, { saved = it }, {}, control = runner).run()
        assertEquals(listOf("assistant", "tool", "assistant"), saved.map { it.role })
        assertTrue(saved.none { "Untrusted screen body" in it.toString() })
        assertFalse(runner.pause())
    }

    @Test fun manualReturnAfterAChangeOfMindDoesNotReadTheScreen() = runBlocking {
        val runner = EtaApiControl(onReturn = { fail("unnecessary screen transfer"); null })
        assertTrue(runner.pause(true))
        assertTrue(runner.steer(EtaLocalSteerRequest("new", "Do not touch Android")))
        assertTrue(runner.resume())
        AgentLoop(JSONArray().put(prompt), tools, EtaProviderId.OPENAI, { _, rows, _ ->
            assertEquals("Do not touch Android", rows.getJSONObject(rows.length() - 1).getString("content"))
            final
        }, { saved = it }, {}, control = runner).run()
        assertEquals("new", saved.single { it.liveClarification }.requestId)
    }

    @Test fun correctionsAndRestartKeepReceiptsButDoNotMarkSkippedActionsAsExecuted() = runBlocking {
        action = { if (it == "first") assertTrue(steer("Now check progress")) }
        runTurn { n ->
            when (n) {
                1 -> orders("first", "second")
                2 -> orders("first").apply { getJSONArray("tool_calls").getJSONObject(0).put("id", "retry") }
                else -> final
            }
        }
        assertEquals(listOf("first"), calls)
        assertTrue(input.last().toString().contains("ALREADY_EXECUTED"))
        val interrupted = saved.dropLast(1)
        AgentLoop(JSONArray().put(prompt), tools, EtaProviderId.OPENAI, { n, rows, _ ->
            if (n == 1) orders("first", "second").apply {
                for (i in 0..1) getJSONArray("tool_calls").getJSONObject(i).put("id", "recovered-$i")
            } else {
                assertTrue(rows.toString().contains("ALREADY_EXECUTED"))
                final
            }
        }, {}, {}, resumeHistory = interrupted, control = EtaApiControl()).run()
        assertEquals(listOf("first", "second"), calls)
    }

    @Test fun repeatedManualTakeoverWhileReadingDiscardsTheFirstSnapshot() = runBlocking {
        var reads = 0
        lateinit var runner: EtaApiControl
        val secondPause = CompletableDeferred<Unit>()
        runner = EtaApiControl(onReturn = {
            if (++reads == 1) {
                assertTrue(runner.pause(manual = true))
                secondPause.complete(Unit)
            }
            """{"app":"com.example","frame":"snapshot-$reads","nodes":[]}"""
        })
        assertTrue(runner.pause(true))
        assertTrue(runner.resume())
        val job = async {
            AgentLoop(JSONArray().put(prompt), tools, EtaProviderId.OPENAI, { _, rows, _ ->
                assertFalse(rows.toString().contains("snapshot-1"))
                assertTrue(rows.toString().contains("snapshot-2"))
                final
            }, {}, {}, control = runner).run()
        }
        withTimeout(3_000) {
            secondPause.await()
            assertTrue(runner.resume())
            job.await()
        }
        assertEquals(2, reads)
    }

    @Test fun onlyASuccessfulAuthorizedTextReadCanEnableAutomaticRefresh() {
        val grant = EtaAppGrant("user", "com.editor", "stable")
        assertNull(etaResumeGrant(null, ANDROID_IMAGE, grant, true))
        assertNull(etaResumeGrant(null, ANDROID_ACTION, grant, true))
        assertEquals(grant, etaResumeGrant(null, ANDROID_READ, grant, true))
        assertEquals(grant, etaResumeGrant(grant, ANDROID_ACTION, grant, true))
        assertNull(etaResumeGrant(grant, ANDROID_ACTION, grant.copy(install = "other"), true))
        assertNull(etaResumeGrant(grant, ANDROID_IMAGE, grant.copy(owner = "other"), true))
        assertNull(etaResumeGrant(grant, ANDROID_READ, grant, false))
        assertNull(etaResumeGrant(grant, ANDROID_READ, null, true))
    }

    @Test fun checkpointsOnlyPersistAcknowledgedPlansAsInterruptedAndLeaveTheLivePlanEditable() {
        val plan = EtaTurnPlan(listOf(EtaPlanStep("now", EtaPlanStatus.Active), EtaPlanStep("later", EtaPlanStatus.Pending)))
        val edited = requireNotNull(plan.replacePending(listOf("read only")))
        val pending = EtaLocalSteerRequest("id", "revise", revisedPlan = edited)
        val rows = listOf(EtaMessage("user", "do work"))
        val before = etaPlanCheckpoint(rows, 0, plan, pending)
        val archived = before.first().turnPlan
        assertEquals(plan.copy(outcome = EtaRunOutcome.Paused), decodeEtaTurnPlan(archived?.archiveJson()))
        assertNull(rows.first().turnPlan)
        assertNull(plan.outcome)
        val matched = rows + EtaMessage("user", "revise", requestId = "id", liveClarification = true)
        val after = etaPlanCheckpoint(matched, 0, plan, pending)
        assertEquals(edited.copy(outcome = EtaRunOutcome.Paused), after.first().turnPlan)
        assertNull(after.last().turnPlan)
        val previous = matched.dropLast(1) + matched.last().copy(requestId = "older")
        assertEquals(archived, etaPlanCheckpoint(previous, 0, plan, pending).first().turnPlan)
        val complete = placeEtaTurnPlan(rows, 0, edited.copy(outcome = EtaRunOutcome.Completed))
        assertSame(complete, etaPlanCheckpoint(complete, 0, plan, pending))
    }
}
