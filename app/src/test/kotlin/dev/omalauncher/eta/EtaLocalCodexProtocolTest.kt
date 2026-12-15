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
        assertFalse(p.has("approvalPolicy") || p.has("approvalsReviewer"))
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

    @Test fun unknownCommandActionsStillYieldDocumentReadsInAnonymousDiagnostics() {
        running()
        val trace = EtaRunTrace(100)
        repeat(2) { index ->
            val start = item("started", "type" to "commandExecution", "id" to "private-$index",
                "command" to "cat /root/private.md", "commandActions" to JSONArray().put(obj("type" to "unknown")))
            val finish = item("completed", "type" to "commandExecution", "id" to "private-$index", "exitCode" to 0)
            start.forEach { trace.record(it, 110L + 20 * index) }
            finish.forEach { trace.record(it, 120L + 20 * index) }
        }
        val snap = trace.finish(160)
        assertEquals(20L, snap.toolsMs)
        assertEquals(listOf(EtaToolCategory.Docs, EtaToolCategory.Docs), snap.calls.map { it.category })
        assertEquals(1, snap.repeatedReads)
        assertFalse(snap.json().toString().contains("private"))
    }

    @Test fun onlyDistinctConsecutiveFailedCommandsWithTheSameOutputPauseCodex() {
        running()
        delta("Checking")
        fun command(id: String, output: String = "missing", exit: Int = 1, cwd: String = "/root") =
            item("completed", "id" to id, "type" to "commandExecution", "command" to "cat file", "cwd" to cwd,
                "exitCode" to exit, "aggregatedOutput" to output, "status" to if (exit == 0) "completed" else "failed")
        repeat(5) { assertTrue(command("duplicate").single() is EtaLocalCodexEvent.Activity) }
        repeat(3) { assertEquals(1, command("elsewhere-$it", cwd = "/root/project").size) }
        repeat(3) { assertEquals(1, command("changed-$it", output = "permission denied", cwd = "/root/project").size) }
        repeat(3) { assertEquals(1, command("before-$it", cwd = "/root/project").size) }
        assertEquals(1, command("success", exit = 0).size)
        repeat(3) { assertEquals(1, command("after-$it", cwd = "/root/project").size) }
        val stopped = command("last", cwd = "/root/project")
        assertTrue((stopped.first() as EtaLocalCodexEvent.Activity).failed)
        assertEquals(EtaLocalCodexEvent.Limited("tool_loop", "Checking"), stopped.last())
        assertTrue(delta("late").isEmpty())
        link.interrupt()
        assertEquals("turn/interrupt", wire.last().getString("method"))
    }

    @Test fun emptyErrorsAndDeclinedCommandsDoNotTriggerTheLoopLimit() {
        running()
        repeat(6) {
            assertEquals(1, item("completed", "id" to "blank-$it", "type" to "commandExecution", "command" to "test -e file",
                "exitCode" to 1, "aggregatedOutput" to "", "status" to "failed").size)
        }
        repeat(6) {
            assertEquals(1, item("completed", "id" to "denied-$it", "type" to "commandExecution", "command" to "cat file",
                "exitCode" to 1, "aggregatedOutput" to "declined", "status" to "declined").size)
        }
        delta("Done")
        assertEquals(EtaLocalCodexEvent.Done("Done"), finished("completed").last())
    }

    private fun usage(used: Any, window: Any, id: String = turn, owner: String = thread) =
        read("thread/tokenUsage/updated", obj("threadId" to owner, "turnId" to id, "tokenUsage" to
            obj("modelContextWindow" to window, "last" to obj("totalTokens" to used), "total" to obj("totalTokens" to 900_000))))

    @Test fun contextMeterUsesOnlyTheActiveTurnAndLastRequest() {
        running()
        assertTrue(usage(850, 1000, owner = "other").isEmpty())
        assertTrue(usage(850, 1000, id = "other").isEmpty())
        assertTrue(usage(850, JSONObject.NULL).isEmpty())
        assertTrue(usage(-1, 1000).isEmpty())
        assertTrue(usage("850", 1000).isEmpty())
        assertTrue(usage(1, 0).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.ContextUsage(84)), usage(849, 1000))
        assertEquals(listOf(EtaLocalCodexEvent.ContextUsage(100)), usage(1050, 1000))
        assertEquals(listOf(EtaLocalCodexEvent.ContextUsage(null)),
            item("completed", "id" to "compact", "type" to "contextCompaction"))
        finished("completed")
        assertTrue(usage(890, 1000).isEmpty())
    }

    @Test fun earlyUsageWaitsForTheTurnAcknowledgement() {
        ready()
        link.turn("hello", emptyList())
        assertTrue(usage(990, 1000, "old").isEmpty())
        assertTrue(usage(850, 1000).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted, EtaLocalCodexEvent.ContextUsage(85)),
            reply(wire.last().get("id"), obj("turn" to obj("id" to turn))))
    }

    @Test fun onlyAnExplicitMissingRolloutCanReplaceTheThread() {
        open(thread)
        val error = obj("code" to -32600, "message" to "no rollout found for thread id $thread")
        val response = obj("id" to wire.last().get("id"), "error" to error)
        assertEquals(listOf(EtaLocalCodexEvent.Failed("thread_missing")), link.read(response.toString()))
        assertEquals("thread/resume", wire.last().getString("method"))
    }

    @Test fun missingHistoryTextCannotMaskAnAuthenticationFailure() {
        open(thread)
        val error = obj("code" to -32600, "message" to "no rollout found", "codexErrorInfo" to "unauthorized")
        val response = obj("id" to wire.last().get("id"), "error" to error)
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed", EtaDiagnosticsIssue.Authentication)), link.read(response.toString()))
    }

    @Test fun preparationSendsNoChatDataAndDoesNotRepeatInitializeWhenTheChatClaimsIt() {
        link.prepare()
        val initialize = wire.single()
        assertEquals("initialize", initialize.getString("method"))
        assertFalse(initialize.getJSONObject("params").has("cwd"))
        assertFalse(initialize.getJSONObject("params").has("developerInstructions"))
        link.open(thread, "/root/guest folder", "Use the launcher's tools")
        assertEquals(1, wire.size)
        reply(initialize.get("id"), JSONObject())
        assertEquals(listOf("initialize", "initialized", "thread/resume"), wire.map { it.getString("method") })
        assertEquals(thread, wire.last().getJSONObject("params").getString("threadId"))
        assertEquals("Use the launcher's tools", wire.last().getJSONObject("params").getString("developerInstructions"))
    }

    @Test fun preparedInitializationCanCompleteBeforeChoosingTheConversation() {
        link.prepare()
        reply(wire.single().get("id"), JSONObject())
        assertEquals(listOf("initialize", "initialized"), wire.map { it.getString("method") })
        link.open(null, "/root/guest folder", "Use the launcher's tools")
        assertEquals("thread/start", wire.last().getString("method"))
        assertEquals(listOf(EtaLocalCodexEvent.Ready(thread)), reply(wire.last().get("id"), obj("thread" to obj("id" to thread))))
    }

    @Test fun aPreparedProcessCannotSkipAnInheritedApprovalProbe() {
        link.prepare()
        assertTrue(runCatching {
            link.open(thread, "/root/guest folder", "Use the launcher's tools", inheritApprovalOnResume = true, fullAccess = false)
        }.isFailure)
        assertEquals("initialize", wire.single().getString("method"))
    }

    @Test fun prewarmingWithPermissionProbeSupportStillProbesOnResume() {
        link.prepare(probeGuestPermissions = true)
        val initialize = wire.single()
        assertTrue(initialize.getJSONObject("params").getJSONObject("capabilities").getBoolean("experimentalApi"))
        reply(initialize.get("id"), JSONObject())
        assertEquals(listOf("initialize", "initialized"), wire.map { it.getString("method") })
        link.open(thread, "/root/guest folder", "Use the launcher's tools", inheritApprovalOnResume = true, fullAccess = false)
        assertEquals("thread/start", wire.last().getString("method"))
        val probe = wire.last().getJSONObject("params")
        assertTrue(probe.getBoolean("ephemeral"))
        assertFalse(probe.has("approvalPolicy") || probe.has("sandbox"))
    }

    @Test fun aSuccessfulTurnCanReuseOnlyTheSameThreadAndContextWithoutLeakingOldState() {
        ready()
        link.turn("First", emptyList())
        val firstRpc = wire.last().getInt("id")
        reply(firstRpc, obj("turn" to obj("id" to turn)))
        started()
        assertTrue(link.steer("receipt", "Clarify first"))
        val steerRpc = wire.last().getInt("id")
        reply(steerRpc, obj("turnId" to turn))
        delta("First reply")
        assertEquals(listOf(EtaLocalCodexEvent.Done("First reply")), finished("completed"))

        assertTrue(link.canReuse(thread, "/root/guest folder", "Use the launcher's tools", false, false))
        assertFalse(link.canReuse("other", "/root/guest folder", "Use the launcher's tools", false, false))
        assertFalse(link.canReuse(thread, "/different", "Use the launcher's tools", false, false))
        assertFalse(link.canReuse(thread, "/root/guest folder", "New instructions", false, false))
        assertFalse(link.canReuse(thread, "/root/guest folder", "Use the launcher's tools", true, false))
        assertFalse(link.canReuse(thread, "/root/guest folder", "Use the launcher's tools", false, true))
        val framesBeforeReuse = wire.size
        assertEquals(EtaLocalCodexEvent.Ready(thread), link.reopen(thread))
        assertEquals(framesBeforeReuse, wire.size)

        link.turn("Second", emptyList())
        val secondRpc = wire.last().getInt("id")
        assertTrue(secondRpc > steerRpc)
        assertNull(link.turnWritten(firstRpc))
        assertTrue(delta("Late old text").isEmpty())
        assertTrue(reply(steerRpc, obj("turnId" to turn)).isEmpty())
        assertEquals(EtaLocalCodexEvent.TurnSent, link.turnWritten(secondRpc))
        assertEquals(listOf(EtaLocalCodexEvent.TurnAccepted), reply(secondRpc, obj("turn" to obj("id" to "second-turn"))))
        assertNull(link.turnWritten(secondRpc))
        assertEquals(listOf(EtaLocalCodexEvent.TurnActive), started(id = "second-turn"))
        assertTrue(link.steer("receipt", "Clarify second"))
        reply(wire.last().getInt("id"), obj("turnId" to "second-turn"))
        assertEquals(listOf(EtaLocalCodexEvent.Text("Second reply")),
            read("item/agentMessage/delta", scoped("turnId" to "second-turn", "itemId" to "reply", "delta" to "Second reply")))
        assertEquals(listOf(EtaLocalCodexEvent.Done("Second reply")),
            read("turn/completed", obj("threadId" to thread, "turn" to obj("id" to "second-turn", "status" to "completed"))))
        assertEquals(1, wire.count { it.optString("method") == "initialize" })
        assertEquals(1, wire.count { it.optString("method") == "thread/start" })
    }

    @Test fun anInterruptedTurnCannotReopenItsProcess() {
        running()
        link.interrupt()
        assertEquals(listOf(EtaLocalCodexEvent.Interrupted), finished("interrupted"))
        assertFalse(link.canReuse(thread, "/root/guest folder", "Use the launcher's tools", false, false))
        assertTrue(runCatching { link.reopen(thread) }.isFailure)
    }

    @Test fun delayedOutputAndApprovalsFromACompletedTurnCannotStopTheNextReply() {
        running()
        delta("First")
        finished("completed")
        link.reopen(thread)
        link.turn("Next", emptyList())
        val next = wire.last().getInt("id")
        repeat(300) { assertTrue(delta("Late old text").isEmpty()) }
        assertTrue(read("item/commandExecution/requestApproval", scoped("itemId" to "old-command", "command" to "pwd"), 79).isEmpty())
        assertEquals(79, wire.last().getInt("id"))
        assertEquals("decline", wire.last().getJSONObject("result").getString("decision"))
        assertTrue(read("item/agentMessage/delta", scoped("turnId" to "new-turn", "itemId" to "reply", "delta" to "New reply")).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted, EtaLocalCodexEvent.Text("New reply")),
            reply(next, obj("turn" to obj("id" to "new-turn"))))
        assertEquals(listOf(EtaLocalCodexEvent.Done("New reply")),
            read("turn/completed", obj("threadId" to thread, "turn" to obj("id" to "new-turn", "status" to "completed"))))
    }

    @Test fun earlyOutputFromAnUnconfirmedNewTurnRemainsBounded() {
        ready()
        link.turn("First", emptyList())
        repeat(256) { assertTrue(delta("Early text").isEmpty()) }
        assertEquals(listOf(EtaLocalCodexEvent.Failed("protocol_limit")), delta("Too many frames"))
    }

    @Test fun failedOrMismatchedResumeNeverCreatesAnotherThread() {
        open(thread)
        assertEquals(listOf("initialize", "initialized", "thread/resume"), wire.map { it.getString("method") })
        assertEquals(thread, wire.last().getJSONObject("params").getString("threadId"))
        assertFalse(wire.last().getJSONObject("params").has("approvalPolicy") || wire.last().getJSONObject("params").has("sandbox"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed")), reply(wire.last().get("id"), obj("thread" to obj("id" to "different"))))
        assertEquals(3, wire.size)
        assertTrue(runCatching { link.turn("hello", emptyList()) }.isFailure)
    }

    @Test fun compactionUsesOnlyTheSavedThreadWithoutRewritingItsInstructions() {
        readyToCompact()
        val resume = wire.last()
        assertEquals("thread/resume", resume.getString("method"))
        assertEquals(thread, resume.getJSONObject("params").getString("threadId"))
        assertFalse(resume.getJSONObject("params").has("developerInstructions"))
        beginCompaction()
        val params = wire.last().getJSONObject("params")
        assertEquals(thread, params.getString("threadId"))
        assertEquals(1, params.length())
        assertEquals(listOf("initialize", "initialized", "thread/resume", "thread/compact/start"), wire.map { it.getString("method") })
    }

    @Test fun compactionWaitsForItsOwnAckEvenWhenTheWholeScopedLifecycleArrivesEarly() {
        readyToCompact()
        val ack = beginCompaction()
        assertTrue(reply(999, JSONObject()).isEmpty())
        assertTrue(started().isEmpty())
        assertTrue(compactionItem("started").isEmpty())
        assertTrue(compactionItem("completed").isEmpty())
        assertTrue(finished("completed").isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Compacted), reply(ack, JSONObject()))
        assertTrue(finished("completed").isEmpty())
    }

    @Test fun successfulAckAndUnrelatedOrDeprecatedNotificationsDoNotConfirmCompaction() {
        readyToCompact()
        val ack = beginCompaction()
        assertTrue(reply(ack, JSONObject()).isEmpty())
        assertTrue(started(owner = "other-thread").isEmpty())
        assertTrue(compactionItem("started", owner = "other-thread").isEmpty())
        assertTrue(compactionItem("completed", owner = "other-thread").isEmpty())
        assertTrue(read("thread/compacted", scoped()).isEmpty())
        assertTrue(started().isEmpty())
        assertTrue(compactionItem("started").isEmpty())
        assertTrue(compactionItem("completed", turnId = "other-turn").isEmpty())
        assertTrue(compactionItem("completed").isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Compacted), finished("completed"))
    }

    @Test fun aCompletedTurnWithoutACompletedCompactionItemIsNotSuccess() {
        readyToCompact()
        assertTrue(reply(beginCompaction(), JSONObject()).isEmpty())
        assertTrue(started().isEmpty())
        assertTrue(compactionItem("started").isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("compact_unconfirmed")), finished("completed"))
    }

    @Test fun aSecondSameThreadTurnMakesAnUnqualifiedAcknowledgementAmbiguous() {
        readyToCompact()
        val ack = beginCompaction()
        assertTrue(started().isEmpty())
        assertTrue(started(id = "different-turn").isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("compact_unconfirmed")), reply(ack, JSONObject()))
    }

    @Test fun aDifferentCompactionItemDoesNotConfirmTheStartedOne() {
        readyToCompact()
        assertTrue(reply(beginCompaction(), JSONObject()).isEmpty())
        assertTrue(started().isEmpty())
        assertTrue(compactionItem("started").isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("compact_unconfirmed")), compactionItem("completed", id = "unrelated"))
    }

    @Test fun rejectingTheRpcDiscardsEarlyEvidenceAndNeverFallsBackToAUserTurn() {
        readyToCompact()
        val ack = beginCompaction()
        assertTrue(started().isEmpty())
        assertTrue(compactionItem("started").isEmpty())
        assertTrue(compactionItem("completed").isEmpty())
        assertTrue(finished("completed").isEmpty())
        val rejected = link.read(obj("id" to ack, "error" to obj("code" to -32601, "message" to "Method not found")).toString())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("compact_unsupported")), rejected)
        assertTrue(wire.none { it.optString("method") in setOf("turn/start", "thread/start") })
    }

    @Test fun aNonEmptyAcknowledgementIsNotTheCodexCompactionReceipt() {
        readyToCompact()
        val ack = beginCompaction()
        assertEquals(listOf(EtaLocalCodexEvent.Failed("compact_unconfirmed")), reply(ack, obj("threadId" to "other-thread")))
    }

    @Test fun compactionTurnFailureIsReportedWithoutItsProviderText() {
        readyToCompact()
        assertTrue(reply(beginCompaction(), JSONObject()).isEmpty())
        assertTrue(started().isEmpty())
        val failure = obj("id" to turn, "status" to "failed", "error" to obj("message" to "private reason"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("compact_failed")), read("turn/completed", obj("threadId" to thread, "turn" to failure)))
    }

    @Test fun stoppingCompactionInterruptsOnlyItsAcknowledgedTurn() {
        readyToCompact()
        val ack = beginCompaction()
        link.interrupt()
        assertEquals("thread/compact/start", wire.last().getString("method"))
        assertTrue(started().isEmpty())
        assertEquals("thread/compact/start", wire.last().getString("method"))
        assertTrue(reply(ack, JSONObject()).isEmpty())
        assertEquals("turn/interrupt", wire.last().getString("method"))
        assertEquals(thread, wire.last().getJSONObject("params").getString("threadId"))
        assertEquals(turn, wire.last().getJSONObject("params").getString("turnId"))
        assertEquals(listOf(EtaLocalCodexEvent.Interrupted), finished("interrupted"))
    }

    private fun readyToCompact() {
        link.openForCompaction(thread, "/root/guest folder")
        reply(wire.last().get("id"), JSONObject())
        assertEquals(listOf(EtaLocalCodexEvent.Ready(thread)), reply(wire.last().get("id"), obj("thread" to obj("id" to thread))))
    }

    private fun beginCompaction(): Any {
        link.compact()
        assertEquals("thread/compact/start", wire.last().getString("method"))
        return wire.last().get("id")
    }

    private fun compactionItem(method: String, id: String = "compact-item", owner: String = thread, turnId: String = turn) =
        read("item/$method", obj("threadId" to owner, "turnId" to turnId, "item" to obj("id" to id, "type" to "contextCompaction")))

    @Test fun imageAndTextGoThroughTheSameGuestTurnWithoutRemoteIdOrShellInterpolation() {
        ready()
        val request = etaArchRequest(thread, "codex", "Посмотри", "a.jpg", byteArrayOf(-1, -40, -1, -39), "note", "hello")!!
        link.turn(request.prompt, request.attachments)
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
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted, EtaLocalCodexEvent.Text("до ")),
            reply(start, obj("turn" to obj("id" to turn))))
        assertTrue(read("item/agentMessage/delta", scoped("turnId" to "else", "itemId" to "foreign", "delta" to "private")).isEmpty())
        assertTrue(read("item/agentMessage/delta", scoped("threadId" to "other", "itemId" to "foreign", "delta" to "private")).isEmpty())
        delta("конца")
        item("completed", "type" to "agentMessage", "id" to "reply", "phase" to "final_answer", "text" to "до конца.")
        assertEquals(listOf(EtaLocalCodexEvent.Done("до конца.")), finished("completed"))
        assertTrue(delta("late").isEmpty())
    }

    @Test fun completedTurnStreamsAnyPreviouslyUnseenAnswerTextBeforeDone() {
        running()
        assertEquals(listOf(EtaLocalCodexEvent.Text("Opening")), delta("Opening"))
        val answer = obj("type" to "agentMessage", "id" to "reply", "phase" to "final_answer", "text" to "Opening and closing.")
        val events = read("turn/completed", obj("threadId" to thread, "turn" to
            obj("id" to turn, "status" to "completed", "items" to JSONArray().put(answer))))
        assertEquals(listOf(EtaLocalCodexEvent.Text(" and closing."), EtaLocalCodexEvent.Done("Opening and closing.")), events)
    }

    @Test fun scopedPlansArrivingBeforeTurnAcknowledgementAreReplayedWithoutInventingStatuses() {
        ready()
        link.turn("Make a change", emptyList())
        val start = wire.last().get("id")
        val entries = JSONArray().put(obj("step" to "Read", "status" to "completed"))
            .put(obj("step" to "Change", "status" to "inProgress"))
            .put(obj("step" to "Verify", "status" to "pending"))
        val event = EtaLocalCodexEvent.PlanUpdated(listOf(
            EtaPlanStep("Read", EtaPlanStatus.Done), EtaPlanStep("Change", EtaPlanStatus.Active), EtaPlanStep("Verify", EtaPlanStatus.Pending),
        ))
        assertTrue(read("turn/plan/updated", scoped("threadId" to "foreign", "plan" to entries)).isEmpty())
        assertTrue(read("turn/plan/updated", scoped("turnId" to "foreign", "plan" to entries)).isEmpty())
        assertTrue(read("turn/plan/updated", scoped("plan" to entries)).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted, event), reply(start, obj("turn" to obj("id" to turn))))
        assertTrue(read("turn/plan/updated", scoped("plan" to JSONArray().put(obj("step" to "Verify", "status" to "guessed")))).isEmpty())
        assertTrue(read("item/plan/delta", scoped("itemId" to "draft-plan", "delta" to "Test output")).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.PlanUpdated(emptyList())), read("turn/plan/updated", scoped("plan" to JSONArray())))
        assertEquals(listOf(EtaLocalCodexEvent.Done("")), finished("completed"))
        assertTrue(read("turn/plan/updated", scoped("plan" to entries)).isEmpty())
    }

    @Test fun stopDoesNotAcceptPlanUpdatesAfterInterruptIsRequested() {
        running()
        val entries = JSONArray().put(obj("step" to "Verify", "status" to "inProgress"))
        assertEquals(listOf(EtaLocalCodexEvent.PlanUpdated(listOf(EtaPlanStep("Verify", EtaPlanStatus.Active)))),
            read("turn/plan/updated", scoped("plan" to entries)))
        link.interrupt()
        assertEquals("turn/interrupt", wire.last().getString("method"))
        assertTrue(read("turn/plan/updated", scoped("plan" to JSONArray().put(obj("step" to "Verify", "status" to "completed")))).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Interrupted), finished("interrupted"))
    }

    @Test fun aTerminalStartAcknowledgementDoesNotWaitForAnotherCompletion() {
        ready()
        link.turn("hello", emptyList())
        val final = obj("id" to "answer", "type" to "agentMessage", "phase" to "final_answer", "text" to "OK")
        val response = obj("turn" to obj("id" to turn, "status" to "completed", "items" to JSONArray().put(final)))
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted, EtaLocalCodexEvent.Text("OK"),
            EtaLocalCodexEvent.Done("OK")), reply(wire.last().get("id"), response))
        assertTrue(finished("completed").isEmpty())
    }

    @Test fun anEarlyCompletionAndTheAcknowledgementCanOnlyFinishOnce() {
        ready()
        link.turn("hello", emptyList())
        val start = wire.last().getInt("id")
        assertTrue(delta("Done").isEmpty())
        assertTrue(finished("completed").isEmpty())
        val events = reply(start, obj("turn" to obj("id" to turn, "status" to "completed")))
        assertEquals(listOf(EtaLocalCodexEvent.Done("Done")), events.filterIsInstance<EtaLocalCodexEvent.Done>())
    }

    @Test fun closingAnotherThreadDoesNotStopAnActiveRequest() {
        running()
        assertTrue(read("thread/closed", obj("threadId" to "unrelated")).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Text("Hello")), delta("Hello"))
        assertEquals(listOf(EtaLocalCodexEvent.Done("Hello")), finished("completed"))
    }

    private fun status(type: String, owner: String = thread) =
        read("thread/status/changed", obj("threadId" to owner, "status" to obj("type" to type)))

    private fun savedReply(id: String = turn): JSONObject {
        val item = obj("type" to "agentMessage", "phase" to "final_answer", "text" to "Saved")
        return obj("data" to JSONArray().put(obj("id" to id, "status" to "completed", "itemsView" to "full",
            "items" to JSONArray().put(item))))
    }

    @Test fun idleDoesNotEndATurnOrCauseAReadAfterNormalCompletion() {
        running()
        assertTrue(status("idle", "other").isEmpty())
        assertNull(link.inactiveTurn)
        delta("Answer")
        val writes = wire.size
        assertTrue(status("idle").isEmpty())
        val key = checkNotNull(link.inactiveTurn)
        assertEquals(listOf(EtaLocalCodexEvent.Done("Answer")), finished("completed"))
        link.verifyInactiveTurn(key)
        assertEquals(writes, wire.size)
        assertNull(link.inactiveTurn)
    }

    @Test fun activityAfterIdleInvalidatesBothDelayedAndInFlightChecks() {
        running()
        status("idle")
        val old = checkNotNull(link.inactiveTurn)
        status("active")
        status("idle")
        val current = checkNotNull(link.inactiveTurn)
        val writes = wire.size
        link.verifyInactiveTurn(old)
        assertEquals(writes, wire.size)
        link.verifyInactiveTurn(current)
        link.verifyInactiveTurn(current)
        assertEquals(writes + 1, wire.size)
        assertEquals("thread/turns/list", wire.last().getString("method"))
        delta("Live reply")
        assertTrue(reply(wire.last().get("id"), savedReply()).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Done("Live reply")), finished("completed"))
    }

    @Test fun anExplicitSavedFailureSurvivesLostErrorAndCompletionEvents() {
        running()
        assertTrue(status("systemError").isEmpty())
        link.verifyInactiveTurn(checkNotNull(link.inactiveTurn))
        val row = obj("id" to turn, "itemsView" to "full", "status" to "failed",
            "error" to obj("codexErrorInfo" to "contextWindowExceeded"))
        val events = reply(wire.last().get("id"), obj("data" to JSONArray().put(row)))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.ContextLimit)), events)
        assertTrue(finished("completed").isEmpty())
    }

    @Test fun anErrorStatusDoesNotAcceptAContradictorySavedSuccess() {
        running()
        status("systemError")
        link.verifyInactiveTurn(checkNotNull(link.inactiveTurn))
        assertTrue(reply(wire.last().get("id"), savedReply()).isEmpty())
        assertTrue(finished("failed").single() is EtaLocalCodexEvent.Failed)
    }

    @Test fun anExplicitSavedInterruptionCannotTurnIntoAnAnswer() {
        running()
        status("idle")
        link.verifyInactiveTurn(checkNotNull(link.inactiveTurn))
        val row = obj("id" to turn, "itemsView" to "full", "status" to "interrupted")
        val events = reply(wire.last().get("id"), obj("data" to JSONArray().put(row)))
        assertEquals(listOf(EtaLocalCodexEvent.Interrupted), events)
        assertTrue(finished("completed").isEmpty())
    }

    @Test fun aSavedAnswerFromAnotherTurnDoesNotReplaceTheLiveReply() {
        running()
        status("idle")
        link.verifyInactiveTurn(checkNotNull(link.inactiveTurn))
        assertTrue(reply(wire.last().get("id"), savedReply("old")).isEmpty())
        status("idle")
        assertNull(link.inactiveTurn)
        delta("This turn")
        assertEquals(listOf(EtaLocalCodexEvent.Done("This turn")), finished("completed"))
    }

    @Test fun anIdleNotificationCannotSkipACommandOrAnApproval() {
        running()
        item("started", "id" to "running", "type" to "commandExecution", "command" to "pwd")
        status("idle")
        assertNull(link.inactiveTurn)
        item("completed", "id" to "running", "type" to "commandExecution", "exitCode" to 0)
        val approval = read("item/commandExecution/requestApproval", scoped("itemId" to "pending", "command" to "pwd"), 42)
        assertTrue(approval.single() is EtaLocalCodexEvent.Approval)
        status("idle")
        assertNull(link.inactiveTurn)
    }

    @Test fun aPendingClarificationPreventsAnIdleCheckFromFinishingTheTurn() {
        running()
        started()
        status("idle")
        link.verifyInactiveTurn(checkNotNull(link.inactiveTurn))
        val check = wire.last().get("id")
        assertTrue(link.steer("pending", "One more thing"))
        assertTrue(reply(check, savedReply()).isEmpty())
    }

    @Test fun losingAThreadWhileWaitingForApprovalDoesNotTreatTheOperationAsCompleted() {
        running()
        val approval = read("item/commandExecution/requestApproval", scoped("itemId" to "pending", "command" to "pwd"), 99)
        assertTrue(approval.single() is EtaLocalCodexEvent.Approval)
        val lost = assertThrows(EtaLocalCodexFailure::class.java) { read("thread/closed", obj("threadId" to thread)) }
        assertNull(lost.readback)
        assertTrue(finished("completed").isEmpty())
    }

    @Test fun anInterruptedStartAcknowledgementCannotBecomeASuccessfulAnswer() {
        ready()
        link.turn("hello", emptyList())
        val response = obj("turn" to obj("id" to turn, "status" to "interrupted"))
        assertEquals(EtaLocalCodexEvent.Interrupted, reply(wire.last().get("id"), response).last())
        assertTrue(finished("completed").isEmpty())
    }

    @Test fun hundredsOfShortProgressMessagesStillLeaveRoomForTheFinalAnswer() {
        running()
        val items = JSONArray()
        repeat(400) { i ->
            val id = "step-$i"
            val body = "Working on $i."
            val item = obj("id" to id, "type" to "agentMessage", "phase" to "commentary", "text" to body)
            items.put(item)
            val prefix = if (i == 0) "" else "\n\n"
            assertEquals(listOf(EtaLocalCodexEvent.Text(prefix + body)), delta(body, id))
            assertTrue(read("item/completed", scoped("item" to item)).isEmpty())
        }
        items.put(obj("id" to "answer", "type" to "agentMessage", "phase" to "final_answer", "text" to "Ready."))
        val completed = obj("id" to turn, "status" to "completed", "items" to items)
        assertEquals(listOf(EtaLocalCodexEvent.Text("\n\nReady."), EtaLocalCodexEvent.Done("Ready.")),
            read("turn/completed", obj("threadId" to thread, "turn" to completed)))
        assertTrue(wire.none { it.optString("method") == "turn/interrupt" })
    }

    @Test fun oversizedMessageIdentifiersStayBoundedWithoutDroppingThePartialReply() {
        running()
        val progress = (0 until 1024).map { "step $it" }
        progress.forEachIndexed { index, text ->
            assertTrue(delta(text, index.toString().padStart(256, '0')).single() is EtaLocalCodexEvent.Text)
        }
        assertEquals(listOf(EtaLocalCodexEvent.Limited(ETA_CONSOLE_OUTPUT_LIMIT, progress.joinToString("\n\n"))),
            delta("more", "next"))
    }

    @Test fun contentOverTheAnswerLimitKeepsPartialTextAndCanInterruptTheActiveTurn() {
        running()
        val prefix = "A".repeat(ETA_CONSOLE_ANSWER_LIMIT - 3)
        assertEquals(listOf(EtaLocalCodexEvent.Text(prefix)), delta(prefix))
        assertEquals(listOf(EtaLocalCodexEvent.Text("BC"), EtaLocalCodexEvent.Limited("output_limit", prefix + "BC")),
            delta("BC😀 beyond"))
        assertTrue(finished("completed").isEmpty())
        link.interrupt()
        assertEquals("turn/interrupt", wire.last().getString("method"))
        assertEquals(turn, wire.last().getJSONObject("params").getString("turnId"))
    }

    @Test fun replyAtTheAnswerLimitIsCompleteAndKeepsEveryMessage() {
        running()
        val prefix = "A".repeat(ETA_CONSOLE_ANSWER_LIMIT - 4)
        assertEquals(listOf(EtaLocalCodexEvent.Text(prefix)), delta(prefix, id = "first"))
        assertEquals(listOf(EtaLocalCodexEvent.Text("\n\n😀")), delta("😀", id = "second"))
        assertEquals(listOf(EtaLocalCodexEvent.Done("$prefix\n\n😀")), finished("completed"))
    }

    @Test fun completeSnapshotOverTheLimitKeepsItsUnseenPrefixAndDoesNotReportDone() {
        running()
        val prefix = "A".repeat(ETA_CONSOLE_ANSWER_LIMIT - 4)
        assertEquals(listOf(EtaLocalCodexEvent.Text(prefix)), delta(prefix))
        val snapshot = obj("type" to "agentMessage", "id" to "reply", "phase" to "final_answer",
            "text" to prefix + "BC😀 beyond")
        val events = read("turn/completed", obj("threadId" to thread, "turn" to
            obj("id" to turn, "status" to "completed", "items" to JSONArray().put(snapshot))))
        assertEquals(listOf(EtaLocalCodexEvent.Text("BC😀"), EtaLocalCodexEvent.Limited("output_limit", prefix + "BC😀")), events)
    }

    @Test fun toolItemsKeepDifferentIdsWhenCommandsCompleteOutOfOrder() {
        running()
        val first = EtaLocalCodexEvent.Activity("commandExecution", "read", false, toolId = "sh1")
        val second = EtaLocalCodexEvent.Activity("commandExecution", "read", false, toolId = "sh2")
        val actions = JSONArray().put(obj("type" to "read"))
        assertEquals(listOf(first), item("started", "type" to first.kind, "id" to "sh1", "commandActions" to actions))
        assertEquals(listOf(second), item("started", "type" to second.kind, "id" to "sh2", "commandActions" to actions))
        assertEquals(listOf(second.copy(completed = true, failed = true)), item("completed",
            "type" to second.kind, "id" to "sh2", "commandActions" to actions, "exitCode" to 2))
        assertEquals(listOf(first.copy(completed = true)), item("completed",
            "type" to first.kind, "id" to "sh1", "commandActions" to actions, "exitCode" to 0))
    }

    @Test fun aWithdrawnApprovalBeforeTheTurnAcknowledgementNeverReachesTheUser() {
        ready()
        link.turn("hello", emptyList())
        val request = wire.last().get("id")
        val command = scoped("itemId" to "sh", "command" to "pwd")
        read("item/commandExecution/requestApproval", command, 17)
        read("item/commandExecution/requestApproval", command, 18)
        read("serverRequest/resolved", obj("threadId" to thread, "requestId" to 17))
        read("serverRequest/resolved", obj("threadId" to "other", "requestId" to 18))
        val events = reply(request, obj("turn" to obj("id" to turn)))
        val pending = events.filterIsInstance<EtaLocalCodexEvent.Approval>().single()
        assertTrue(link.answer(pending.id, false))
        assertEquals(18, wire.last().getInt("id"))
        assertTrue(wire.none { it.opt("id") == 17 })
    }

    @Test fun exceedingTheCodexQueueDeclinesOnlyTheExcessAndLeavesAllOtherDecisionsPending() {
        running()
        fun ask(rpc: Int) = read("item/commandExecution/requestApproval", scoped("itemId" to "sh-$rpc", "command" to "pwd"), rpc)
        val requests = (100..115).map { ask(it).single() as EtaLocalCodexEvent.Approval }
        assertTrue(ask(116).isEmpty())
        assertEquals(116, wire.last().getInt("id"))
        assertEquals("decline", wire.last().getJSONObject("result").getString("decision"))
        requests.forEachIndexed { index, request ->
            assertTrue(link.answer(request.id, false))
            assertEquals(100 + index, wire.last().getInt("id"))
        }
        assertTrue(ask(117).single() is EtaLocalCodexEvent.Approval)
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

    @Test fun recoveryActivityUsesOnlyStructuredFilePathsAndRetainsThemThroughCompletion() {
        running()
        val move = obj("path" to "/root/old.owl", "kind" to obj("type" to "update", "movePath" to "/root/new.owl"),
            "diff" to "never save patch contents")
        val extra = obj("path" to "notes.txt", "kind" to obj("type" to "add"))
        val started = item("started", "type" to "fileChange", "id" to "file-1", "changes" to JSONArray().put(move).put(extra))
            .single() as EtaLocalCodexEvent.Activity
        assertEquals(listOf("/root/old.owl", "/root/new.owl", "notes.txt"), started.paths)
        val completed = item("completed", "type" to "fileChange", "id" to "file-1", "status" to "failed")
            .single() as EtaLocalCodexEvent.Activity
        assertEquals(started.paths, completed.paths)
        assertTrue(completed.completed && completed.failed)
        val command = item("started", "type" to "commandExecution", "id" to "cmd-1", "command" to "touch /root/new.owl",
            "changes" to JSONArray().put(move)).single() as EtaLocalCodexEvent.Activity
        assertTrue(command.paths.isEmpty())
    }

    private fun started(id: String = turn, owner: String = thread) =
        read("turn/started", obj("threadId" to owner, "turn" to obj("id" to id, "status" to "inProgress")))

    @Test fun steerNeedsTheCurrentStartedTurnAndExactAcknowledgementBeforeAnotherInput() {
        assertFalse(link.steer("draft-1", "добавь дату"))
        running()
        assertTrue(started(owner = "foreign").isEmpty())
        assertTrue(started("old-turn").isEmpty())
        assertFalse(link.steer("draft-1", "добавь дату"))
        assertEquals(listOf(EtaLocalCodexEvent.TurnActive), started())
        assertTrue(started().isEmpty())
        assertTrue(link.steer("draft-1", "добавь дату"))
        val req = wire.last()
        val p = req.getJSONObject("params")
        assertEquals("turn/steer", req.getString("method"))
        assertEquals(setOf("threadId", "expectedTurnId", "input"), p.keys().asSequence().toSet())
        assertEquals(turn, p.getString("expectedTurnId"))
        assertEquals(thread, p.getString("threadId"))
        assertEquals("text", p.getJSONArray("input").getJSONObject(0).getString("type"))
        assertEquals("добавь дату", p.getJSONArray("input").getJSONObject(0).getString("text"))
        assertFalse(link.steer("draft-2", "another"))
        assertTrue(reply(999, obj("turnId" to turn)).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.SteerResult("draft-1", true)), reply(req.get("id"), obj("turnId" to turn)))
        assertFalse(link.steer("draft-1", "duplicate"))
        assertTrue(link.steer("draft-2", "another"))
        val refused = obj("id" to wire.last().get("id"), "error" to obj("code" to -32600, "message" to "not active"))
        assertEquals(listOf(EtaLocalCodexEvent.SteerResult("draft-2", false)), link.read(refused.toString()))
    }

    @Test fun noSteerBeforeReadyAfterCancelOrOutsideBoundsAndNoImplicitRetryAfterAmbiguousReply() {
        ready()
        link.turn("hello", emptyList())
        val start = wire.last().get("id")
        assertTrue(started().isEmpty())
        assertFalse(link.steer("0", "pending"))
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted, EtaLocalCodexEvent.TurnActive),
            reply(start, obj("turn" to obj("id" to turn))))
        assertFalse(link.steer("b", "   "))
        assertFalse(link.steer("big", "a".repeat(ETA_LOCAL_STEER_LIMIT + 1)))
        assertFalse(link.steer("", "ok"))
        assertTrue(link.steer("1", "ok"))
        assertEquals(listOf(EtaLocalCodexEvent.SteerResult("1", null)), reply(wire.last().get("id"), JSONObject()))
        assertTrue(link.steer("2", "new"))
        assertEquals(listOf(EtaLocalCodexEvent.SteerResult("2", false)), reply(wire.last().get("id"), obj("turnId" to "wrong")))
        assertTrue(link.steer("3", "at the end"))
        val pending = wire.last().get("id")
        link.interrupt()
        assertFalse(link.steer("4", "after stop"))
        assertEquals(listOf(EtaLocalCodexEvent.SteerResult("3", null), EtaLocalCodexEvent.Interrupted), finished("interrupted"))
        assertTrue(reply(pending, obj("turnId" to turn)).isEmpty())
        assertFalse(link.steer("4", "after close"))
        assertEquals(3, wire.count { it.optString("method") == "turn/steer" })
    }

    @Test fun onlyTheContinuationRemainsAfterEachConfirmedClarification() {
        running()
        started()
        delta("Before. ")
        acceptClarification("first")
        assertEquals(listOf(EtaLocalCodexEvent.Text("Between. ")), delta("Between. "))
        acceptClarification("second")
        assertEquals(listOf(EtaLocalCodexEvent.Text("After.")), delta("After."))
        item("completed", "type" to "agentMessage", "id" to "reply", "phase" to "final_answer",
            "text" to "Before. Between. After.")
        assertEquals(listOf(EtaLocalCodexEvent.Done("Before. Between. After.", continuation = "After.")), finished("completed"))
    }

    @Test fun aSeparateFinalAnswerCanRepeatWordsFromBeforeTheClarification() {
        running()
        started()
        delta("Starting now.")
        acceptClarification("first")
        assertEquals(listOf(EtaLocalCodexEvent.Text("Starting now. Done.")), delta("Starting now. Done.", id = "final"))
        item("completed", "type" to "agentMessage", "id" to "final", "phase" to "final_answer",
            "text" to "Starting now. Done.")
        assertEquals(listOf(EtaLocalCodexEvent.Done("Starting now. Done.", continuation = "Starting now. Done.")), finished("completed"))
    }

    @Test fun finishingWithOnlyTextAlreadyShownDoesNotRepeatItBelowTheClarification() {
        running()
        started()
        delta("Already shown.")
        acceptClarification("first")
        assertEquals(listOf(EtaLocalCodexEvent.Done("Already shown.", continuation = "")), finished("completed"))
    }

    @Test fun aCorrectedItemThatWasNeverStreamedIsStillIncludedInTheFinalReply() {
        running()
        started()
        delta("A draft.")
        assertTrue(item("completed", "type" to "agentMessage", "id" to "reply", "phase" to "final_answer",
            "text" to "The corrected answer.").isEmpty())
        delta("Notes.", id = "other")
        acceptClarification("first")
        assertEquals(listOf(EtaLocalCodexEvent.Done("The corrected answer.", continuation = "The corrected answer.")),
            finished("completed"))
    }

    @Test fun aRejectedClarificationDoesNotCutTheReply() {
        running()
        started()
        delta("First. ")
        assertTrue(link.steer("declined", "Keep going"))
        assertEquals(listOf(EtaLocalCodexEvent.SteerResult("declined", false)),
            reply(wire.last().get("id"), obj("turnId" to "wrong")))
        delta("Last.")
        assertEquals(listOf(EtaLocalCodexEvent.Done("First. Last.")), finished("completed"))
    }

    @Test fun outputLimitKeepsOnlyTheUnsavedContinuationForTheChat() {
        running()
        started()
        val before = "a".repeat(ETA_CONSOLE_ANSWER_LIMIT - 2)
        delta(before)
        acceptClarification("first")
        assertEquals(listOf(EtaLocalCodexEvent.Text("bb"),
            EtaLocalCodexEvent.Limited(ETA_CONSOLE_OUTPUT_LIMIT, before + "bb", continuation = "bb")), delta("bbb"))
    }

    private fun acceptClarification(id: String) {
        assertTrue(link.steer(id, "Add this"))
        assertEquals(listOf(EtaLocalCodexEvent.SteerResult(id, true)), reply(wire.last().get("id"), obj("turnId" to turn)))
    }

    private val probe = "e20477e3-48d0-4636-94bd-7a8a8dcf73f5"
    private val readOnly = obj("type" to "readOnly", "networkAccess" to false)
    private val fullSandbox = obj("type" to "dangerFullAccess")

    @Test fun optedInFullAccessRequiresAnExactServerReceiptAndNeverRollsBackOnRejection() {
        for (resume in listOf(null, thread)) {
            for (acknowledged in listOf(true, false)) {
                val sent = mutableListOf<JSONObject>()
                val client = EtaLocalCodexProtocol { sent.add(JSONObject(it)) }
                client.open(resume, "/root", "scope", inheritApprovalOnResume = true, fullAccess = true)
                fun ack(result: JSONObject) = client.read(obj("id" to sent.last().get("id"), "result" to result).toString())
                ack(JSONObject())
                assertEquals(if (resume == null) "thread/start" else "thread/resume", sent.last().getString("method"))
                val params = sent.last().getJSONObject("params")
                assertEquals("never", params.getString("approvalPolicy"))
                assertEquals("danger-full-access", params.getString("sandbox"))
                val result = obj("thread" to obj("id" to thread), "approvalPolicy" to "never", "sandbox" to if (acknowledged) fullSandbox else readOnly)
                assertEquals(listOf(if (acknowledged) EtaLocalCodexEvent.Ready(thread) else EtaLocalCodexEvent.Failed("permission_unavailable")), ack(result))
                if (!acknowledged) assertTrue(runCatching { client.turn("don't run", emptyList()) }.isFailure)
            }
        }
        link.open(thread, "/root", "scope", fullAccess = true)
        reply(wire.last().get("id"), JSONObject())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("permission_unavailable")), link.read(obj("id" to wire.last().get("id"),
            "error" to obj("code" to -32600, "message" to "blocked by requirements")).toString()))
        assertEquals(3, wire.size)
    }

    private fun beginRestore() {
        link.open(thread, "/root/guest folder", "Use the launcher", inheritApprovalOnResume = true)
        assertTrue(wire.last().getJSONObject("params").getJSONObject("capabilities").getBoolean("experimentalApi"))
        reply(wire.last().get("id"), JSONObject())
        assertEquals("thread/start", wire.last().getString("method"))
        val params = wire.last().getJSONObject("params")
        assertEquals("/root/guest folder", params.getString("cwd"))
        assertTrue(params.getBoolean("ephemeral"))
        assertFalse(params.has("approvalPolicy") || params.has("sandbox"))
    }

    @Test fun restoresEffectiveSandboxAndGranularApprovalFromAnUnusedEphemeralThread() {
        val granular = obj("granular" to obj("sandbox_approval" to true, "rules" to false, "mcp_elicitations" to false,
            "request_permissions" to false, "skill_approval" to true))
        beginRestore()
        assertTrue(reply(wire.last().get("id"), obj("thread" to obj("id" to probe, "ephemeral" to true),
            "approvalPolicy" to granular, "sandbox" to readOnly)).isEmpty())
        assertEquals("thread/unsubscribe", wire.last().getString("method"))
        assertEquals(probe, wire.last().getJSONObject("params").getString("threadId"))
        reply(wire.last().get("id"), obj("status" to "unsubscribed"))
        assertEquals("thread/resume", wire.last().getString("method"))
        val params = wire.last().getJSONObject("params")
        assertEquals(thread, params.getString("threadId"))
        assertEquals("read-only", params.getString("sandbox"))
        val actual = params.getJSONObject("approvalPolicy").getJSONObject("granular")
        val expected = granular.getJSONObject("granular")
        assertEquals(expected.length(), actual.length())
        expected.keys().forEach { assertEquals(expected.getBoolean(it), actual.getBoolean(it)) }
        assertEquals(listOf(EtaLocalCodexEvent.Ready(thread)), reply(wire.last().get("id"),
            obj("thread" to obj("id" to thread), "sandbox" to obj("networkAccess" to false, "type" to "readOnly"), "approvalPolicy" to granular)))
        assertTrue(wire.none { it.optString("method") == "turn/start" })
    }

    @Test fun failureToResolveGuestDefaultsCannotResumeWithPreviousFullAccess() {
        beginRestore()
        val out = reply(wire.last().get("id"), obj("thread" to obj("id" to thread, "ephemeral" to false),
            "approvalPolicy" to "never", "sandbox" to fullSandbox))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("permission_unavailable")), out)
        assertTrue(wire.none { it.optString("method") == "thread/resume" })
        assertTrue(runCatching { link.turn("stop", emptyList()) }.isFailure)
    }

    @Test fun sandboxDifferencesWithinTheSameModeAreNotAccepted() {
        beginRestore()
        reply(wire.last().get("id"), obj("thread" to obj("id" to probe, "ephemeral" to true), "approvalPolicy" to "on-request", "sandbox" to readOnly))
        reply(wire.last().get("id"), obj("status" to "unsubscribed"))
        val out = reply(wire.last().get("id"), obj("thread" to obj("id" to thread), "approvalPolicy" to "on-request",
            "sandbox" to obj("type" to "readOnly", "networkAccess" to true)))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("permission_unavailable")), out)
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
        val retry = read("error", scoped("willRetry" to true, "error" to obj("message" to "provider details",
            "codexErrorInfo" to obj("responseStreamDisconnected" to obj("httpStatusCode" to JSONObject.NULL)))))
        assertEquals(listOf(EtaLocalCodexEvent.TurnRetry(EtaDiagnosticsIssue.Network,
            EtaCodexConnectionError(EtaCodexConnectionCode.StreamDisconnected, null))), retry)
        assertTrue(read("error", scoped("turnId" to "foreign", "willRetry" to false)).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("turn_failed")), read("error", scoped("willRetry" to false)))
        assertTrue(finished("failed").isEmpty())
    }

    @Test fun onlyScopedProgressAdvancesTheWatchdogEvenWhenTheUiCoalescesActivity() {
        running()
        val accepted = link.progressSequence
        val command = "item/commandExecution/outputDelta"
        val reasoning = "item/reasoning/summaryTextDelta"
        val output = scoped("itemId" to "cmd", "delta" to "private output")
        val thought = scoped("itemId" to "think", "delta" to "private summary")
        assertTrue(read(command, scoped("turnId" to "old", "itemId" to "cmd", "delta" to "old")).isEmpty())
        assertTrue(read(command, scoped("threadId" to "other", "itemId" to "cmd", "delta" to "old")).isEmpty())
        assertTrue(read(command, scoped("itemId" to "cmd", "delta" to "   ")).isEmpty())
        assertTrue(read(command, scoped("delta" to "unscoped")).isEmpty())
        assertTrue(read(command, scoped("itemId" to " ", "delta" to "invalid")).isEmpty())
        assertTrue(read(reasoning, scoped("itemId" to "think", "delta" to 123)).isEmpty())
        assertTrue(read("unknown", output).isEmpty())
        assertTrue(reply(999, obj("turn" to obj("id" to turn))).isEmpty())
        usage(100, 1000)
        read("error", scoped("willRetry" to true))
        assertEquals(accepted, link.progressSequence)
        assertEquals(listOf(EtaLocalCodexEvent.ModelActivity), read(reasoning, thought))
        assertTrue(read(reasoning, thought).isEmpty())
        assertTrue(read("item/reasoning/textDelta", thought).isEmpty())
        assertEquals(accepted + 3, link.progressSequence)
        item("started", "type" to "commandExecution", "id" to "cmd", "command" to "pwd")
        assertTrue(read(command, output).isEmpty())
        assertTrue(read(command, output).isEmpty())
        assertEquals(accepted + 6, link.progressSequence)
        delta("visible")
        assertEquals(accepted + 7, link.progressSequence)
        assertEquals(EtaCodexReadback(thread, turn), link.interruptedTurn())
        link.interrupt()
        assertTrue(read(command, output).isEmpty())
        assertNull(link.interruptedTurn())
        assertEquals(accepted + 7, link.progressSequence)
        assertEquals(1, wire.count { it.optString("method") == "turn/start" })
    }

    @Test fun aRepeatedPlanOrAnUnrelatedApprovalDoesNotKeepAStalledTurnAlive() {
        running()
        val plan = scoped("plan" to JSONArray().put(obj("step" to "Check", "status" to "inProgress")))
        val initial = link.progressSequence
        read("turn/plan/updated", plan)
        read("turn/plan/updated", plan)
        assertEquals(initial + 1, link.progressSequence)
        read("item/commandExecution/requestApproval", scoped("itemId" to "sh", "command" to "pwd"), 17)
        assertNull(link.interruptedTurn())
        read("serverRequest/resolved", obj("threadId" to thread, "requestId" to 18))
        assertEquals(initial + 2, link.progressSequence)
        read("serverRequest/resolved", obj("threadId" to thread, "requestId" to 17))
        assertEquals(initial + 3, link.progressSequence)
        assertEquals(EtaCodexReadback(thread, turn), link.interruptedTurn())
    }

    @Test fun catalogueTrafficIsNotPromptDispatchAndReusingAThreadResetsOnlyTheDispatchFlag() {
        ready()
        link.configuredTurn("hello", emptyList(), EtaConsoleSettings("chosen"))
        assertEquals("model/list", wire.last().getString("method"))
        assertFalse(link.promptSent)
        reply(wire.last().get("id"), obj("data" to JSONArray(), "nextCursor" to "page-2"))
        assertFalse(link.promptSent)
        assertEquals(0L, link.progressSequence)
        reply(wire.last().get("id"), obj("data" to JSONArray().put(obj("model" to "chosen"))))
        assertEquals("turn/start", wire.last().getString("method"))
        assertTrue(link.promptSent)
        assertNull(link.interruptedTurn())
        assertEquals(0L, link.progressSequence)
        reply(wire.last().get("id"), obj("turn" to obj("id" to turn)))
        delta("Done")
        finished("completed")
        val previous = link.progressSequence
        assertTrue(previous > 0L)
        link.reopen(thread)
        assertFalse(link.promptSent)
        link.turn("again", emptyList())
        assertTrue(link.promptSent)
        assertTrue(delta("late").isEmpty())
        assertEquals(previous, link.progressSequence)
        reply(wire.last().get("id"), obj("turn" to obj("id" to "next")))
        assertEquals(previous + 1, link.progressSequence)
    }

    @Test fun aReasoningSummarySignalsActivityWithoutExposingTheSummaryOrAcceptingAnotherTurn() {
        ready()
        link.turn("hello", emptyList())
        val request = wire.last().getInt("id")
        val method = "item/reasoning/summaryTextDelta"
        assertTrue(read(method, scoped("turnId" to "earlier", "itemId" to "old", "delta" to "irrelevant")).isEmpty())
        assertTrue(read(method, scoped("itemId" to "summary", "delta" to "provider summary")).isEmpty())
        val events = reply(request, obj("turn" to obj("id" to turn)))
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted, EtaLocalCodexEvent.ModelActivity), events)
        assertFalse(events.any { it is EtaLocalCodexEvent.Text || "provider summary" in it.toString() })
        assertTrue(read(method, scoped("turnId" to "earlier", "itemId" to "old", "delta" to "irrelevant")).isEmpty())
    }

    @Test fun earlyReasoningBurstsPreserveOneActivitySignalOnEachSideOfARetry() {
        ready()
        link.turn("hello", emptyList())
        val request = wire.last().getInt("id")
        val method = "item/reasoning/summaryTextDelta"
        val chunk = "x".repeat(4_096)
        repeat(300) { assertTrue(read(method, scoped("itemId" to "a", "delta" to chunk)).isEmpty()) }
        assertTrue(read("error", scoped("willRetry" to true)).isEmpty())
        repeat(300) { assertTrue(read(method, scoped("itemId" to "b", "delta" to chunk)).isEmpty()) }
        assertTrue(delta("Visible answer").isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.TurnAccepted, EtaLocalCodexEvent.ModelActivity,
            EtaLocalCodexEvent.TurnRetry(null), EtaLocalCodexEvent.ModelActivity, EtaLocalCodexEvent.Text("Visible answer")),
            reply(request, obj("turn" to obj("id" to turn))))
    }

    @Test fun codexReportsARejectedStartWithNoAcceptanceOrSecondSend() {
        ready()
        link.turn("hello", emptyList())
        val error = obj("code" to -32602, "message" to "private provider data",
            "data" to obj("codexErrorInfo" to "modelNotFound"))
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.Options)),
            link.read(obj("id" to wire.last().get("id"), "error" to error).toString()))
        assertEquals(1, wire.count { it.optString("method") == "turn/start" })
    }

    @Test fun codexReportsAStructuredFailureAfterAnAcceptedTurn() {
        running()
        val failure = obj("id" to turn, "status" to "failed", "error" to obj("codexErrorInfo" to "contextWindowExceeded"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.ContextLimit)),
            read("turn/completed", obj("threadId" to thread, "turn" to failure)))
    }

    @Test fun aTerminalModelErrorKeepsItsHttpStatusAndOnlyTheKnownConnectionCode() {
        running()
        val error = obj("message" to "private provider data", "codexErrorInfo" to
            obj("responseTooManyFailedAttempts" to obj("httpStatusCode" to 503)))
        val events = read("error", scoped("willRetry" to false, "error" to error))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.ProviderUnavailable,
            EtaCodexConnectionError(EtaCodexConnectionCode.RetryLimit, 503))), events)
        assertTrue(finished("failed").isEmpty())
    }

    @Test fun openingAThreadReportsTheAppServerOverloadBeforeAnyTurnIsSent() {
        open()
        val error = obj("code" to -32001, "message" to "private server details")
        val events = link.read(obj("id" to wire.last().get("id"), "error" to error).toString())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("thread_failed", EtaDiagnosticsIssue.Busy)), events)
        assertFalse(wire.any { it.optString("method") == "turn/start" })
    }

    @Test fun anUncachedModelLookupPreservesTheSpecificProviderFailure() {
        ready()
        link.configuredTurn("hello", emptyList(), EtaConsoleSettings("another-model"))
        assertEquals("model/list", wire.last().getString("method"))
        val error = obj("code" to -32603, "data" to obj("codexErrorInfo" to "unauthorized"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("options_unavailable", EtaDiagnosticsIssue.Authentication)),
            link.read(obj("id" to wire.last().get("id"), "error" to error).toString()))
        assertFalse(wire.any { it.optString("method") == "turn/start" })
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
