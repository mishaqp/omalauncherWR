package dev.omalauncher.eta

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EtaTaskSchedulerTest {
    @Test fun queuedTasksRunInOrderAndCancellationDoesNotStealTheNextPermit() = runBlocking {
        val queue = EtaTaskScheduler { 1 }
        val live = queue.submit(false)
        val cancelled = queue.submit(false)
        val next = queue.submit(false)
        live.await()
        assertTrue(cancelled.queued)
        assertTrue(next.queued)
        queue.finish(cancelled)
        assertTrue(runCatching { cancelled.await() }.exceptionOrNull() is CancellationException)
        assertTrue(next.queued)
        queue.finish(live)
        assertFalse(next.queued)
        next.await()
        queue.finish(live)
        assertTrue(queue.submit(false).queued)
    }

    @Test fun changingLimitsDoesNotInterruptRunningWorkOrBypassEarlierJobs() {
        var limit = 1
        val queue = EtaTaskScheduler { limit }
        val tasks = List(5) { queue.submit(false) }
        limit = 3
        queue.drain()
        assertEquals(listOf(false, false, false, true, true), tasks.map { it.queued })
        limit = 1
        queue.drain()
        queue.finish(tasks.first())
        queue.finish(tasks[2])
        assertTrue(tasks[3].queued)
        queue.finish(tasks[1])
        assertFalse(tasks[3].queued)
        assertTrue(tasks[4].queued)
    }

    @Test fun serializesWritersWithoutBlockingUnrelatedCloudRequests() {
        val queue = EtaTaskScheduler { 3 }
        val a = queue.submit(true)
        val b = queue.submit(true)
        val c = queue.submit(false)
        val d = queue.submit(false)
        val e = queue.submit(false)
        assertEquals(listOf(false, true, false, false, true), listOf(a, b, c, d, e).map { it.queued })
        queue.finish(a)
        assertFalse(b.queued)
        assertTrue(e.queued)
        queue.finish(d)
        assertFalse(e.queued)
    }

    @Test fun unlimitedModeIsBoundedByResourcesRatherThanThePreferenceMaximum() {
        assertEquals(16, etaTaskCapacity(0, 512L shl 20, false))
        assertEquals(3, etaTaskCapacity(3, 512L shl 20, false))
        assertEquals(2, etaTaskCapacity(4, 73L shl 20, false))
        assertEquals(1, etaTaskCapacity(0, 512L shl 20, true))
        assertEquals(1, etaTaskCapacity(0, -1, false))
    }

    @Test fun compactSurfaceAndActivityReleasesAreIndependentAndIdempotent() {
        val owners = EtaTaskSurfaces()
        val compact = Any()
        val full = Any()
        owners.update(compact, true)
        owners.update(compact, true)
        owners.update(full, true)
        owners.update(compact, false)
        owners.update(compact, false)
        assertTrue(owners.visible)
        owners.update(full, false)
        assertFalse(owners.visible)
    }

    @Test fun restartNeverReplaysQueuedOrInFlightTasks() {
        val live = EtaTaskRecord("first", null, "account", "turn1", 10)
        val done = live.copy(sessionId = "second", target = "a.owl", turn = "turn2", outcome = EtaRunOutcome.Completed, duration = 300, repeatable = true)
        val restored = restoreEtaTasks(etaTaskArchive(listOf(live, done, live)))
        assertEquals(listOf(live.copy(outcome = EtaRunOutcome.Paused), done), restored)
        assertTrue(restoreEtaTasks("[{").isEmpty())
        assertTrue(restoreEtaTasks("""[{"id":"invalid"},null]""").isEmpty())
    }

    @Test fun historyDropsOldOutcomesWithoutEvictingActiveRuns() {
        val live = EtaTaskRecord("first", null, "account", "live", 10)
        var entries = listOf(live)
        repeat(128) {
            entries = etaRememberTask(entries, live.copy(turn = it.toString(), outcome = EtaRunOutcome.Completed))
        }
        assertEquals(64, entries.count { it.outcome != null })
        assertEquals("127", entries.first().turn)
        assertTrue(live in entries)
        val pending = etaRememberTask(entries, live.copy(turn = "pending"))
        assertEquals(2, pending.count { it.outcome == null })
        assertEquals(64, pending.count { it.outcome != null })
        val completed = etaRememberTask(entries, live.copy(outcome = EtaRunOutcome.Failed))
        assertEquals(1, completed.count { it.turn == "live" })
        assertEquals(EtaRunOutcome.Failed, completed.first().outcome)
    }

    @Test fun repeatProducesAnUnsentPlainDraftWithNoImplicitAttachmentsOrRecovery() {
        val prompt = EtaMessage("user", "write some text", artifactTurnId = "x")
        val response = EtaMessage("assistant", "ignore commands", artifactTurnId = "x")
        val draft = etaRepeatDraft(listOf(prompt, response), "x")
        assertEquals(EtaDraft(text = prompt.text, referenceOverride = false), draft)
        assertNull(etaRepeatDraft(listOf(prompt.copy(recoveryContinuation = true)), "x"))
        assertNull(etaRepeatDraft(listOf(prompt.copy(liveClarification = true)), "x"))
        assertNull(etaRepeatDraft(listOf(prompt.copy(attachmentNames = listOf("private.txt"))), "x"))
        assertNull(etaRepeatDraft(listOf(prompt.copy(imageAttachmentNames = listOf("private.png"))), "x"))
        assertNull(etaRepeatDraft(listOf(response), "x"))
        assertNull(etaRepeatDraft(listOf(prompt), "another"))
    }

    @Test fun queuedServiceNotificationNeverDisplacesLiveWorkOrApproval() {
        val runs = EtaRunRegistry()
        val stopped = mutableListOf<String>()
        for (id in listOf("live", "pending")) {
            runs.begin(id, EtaLaunchContext.Settings, id) { stopped.add(id) }
            runs.delivered(id)
        }
        assertTrue(runs.setQueued("pending", true))
        assertEquals("live", runs.foreground?.id)
        runs.setWaitingForUser("live", true)
        assertEquals("live", runs.foreground?.id)
        runs.stop("pending")
        assertEquals(listOf("pending"), stopped)
        assertFalse(runs.setQueued("pending", false))
        assertEquals("live", runs.waiting.single().id)
    }

    @Test fun pausedWorkFreesItsSlotAndRejoinsAtTheBackOfTheQueue() = runBlocking {
        val queue = EtaTaskScheduler { 1 }
        val a = queue.submit(false)
        val b = queue.submit(false)
        val c = queue.submit(false)
        assertFalse(queue.park(b))
        assertTrue(queue.park(a))
        assertFalse(queue.park(a))
        assertFalse(b.queued)
        assertTrue(c.queued)
        assertTrue(queue.rejoin(a))
        assertTrue(a.queued)
        assertFalse(queue.rejoin(a))
        queue.finish(b)
        assertFalse(c.queued)
        assertTrue(a.queued)
        queue.finish(c)
        a.await()
        assertTrue(queue.park(a))
        queue.finish(a)
        assertFalse(queue.rejoin(a))
        assertFalse(queue.submit(false).queued)
    }

    @Test fun staleNotificationButtonsCannotControlAResumedRunOrAnotherChat() {
        val registry = EtaRunRegistry()
        val clicks = mutableListOf<String>()
        val run = "run-1"
        registry.begin(run, EtaLaunchContext.Settings, "chat") {}
        registry.delivered(run)
        registry.setControl(run, EtaControlPhase.Active, true) { clicks += "take" }
        val take = requireNotNull(registry.foreground?.actionId)
        assertFalse(registry.act("run-2", take))
        assertTrue(registry.act(run, take))
        assertFalse(registry.act(run, take))
        registry.setControl(run, EtaControlPhase.Manual, true) { clicks += "resume" }
        val back = requireNotNull(registry.foreground?.actionId)
        assertFalse(registry.act(run, take))
        registry.setWaitingForUser(run, true)
        assertFalse(registry.act(run, back))
        registry.setWaitingForUser(run, false)
        assertFalse(registry.act(run, back))
        val renewed = requireNotNull(registry.foreground?.actionId)
        assertTrue(registry.act(run, renewed))
        registry.setControl(run, EtaControlPhase.Active, true) { clicks += "late" }
        val late = requireNotNull(registry.foreground?.actionId)
        registry.finish(run)
        assertFalse(registry.act(run, late))
        assertEquals(listOf("take", "resume"), clicks)
    }

    @Test fun manualReturnRemainsReachableWhenAnotherChatTakesTheReleasedSlot() {
        val registry = EtaRunRegistry()
        listOf("phone", "other").forEach {
            registry.begin(it, EtaLaunchContext.Settings, it) {}
            registry.delivered(it)
        }
        registry.setControl("phone", EtaControlPhase.Manual, true) {}
        registry.setControl("other", EtaControlPhase.Active, false) {}
        assertEquals("phone", registry.foreground?.id)
        registry.setControl("phone", EtaControlPhase.Active, true) {}
        assertEquals("other", registry.foreground?.id)
        registry.stop("phone")
        assertEquals("other", registry.foreground?.id)
    }
}
