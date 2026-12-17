package dev.omalauncher.eta

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EtaRunAttemptTest {
    @Test fun cancellingAStartedTaskFinalizesItsCheckpointAndReleasesExactlyOneSlot() = runBlocking {
        val queue = EtaTaskScheduler { 2 }
        val ticket = queue.submit(false)
        val other = queue.submit(false)
        val next = queue.submit(false)
        val started = CompletableDeferred<Unit>()
        var running = true
        var calls = 0
        var stopped = false
        val job = launch {
            etaRunAttempt(work = {
                ticket.await()
                started.complete(Unit)
                awaitCancellation()
            }, cancelled = { stopped = true }, conflict = { fail() }, failed = { fail() }, finish = {
                withContext(Dispatchers.IO) { calls++ }
                running = false
                queue.finish(ticket)
            })
        }
        withTimeout(3_000) {
            started.await()
            job.cancelAndJoin()
            next.await()
        }
        assertTrue(job.isCancelled)
        assertTrue(stopped)
        assertFalse(running)
        assertEquals(1, calls)
        assertTrue(queue.submit(false).queued)
        queue.finish(other)
    }

    @Test fun conflictsAndProviderFailuresFinishAfterTheirSpecificHandlers() = runBlocking {
        val events = mutableListOf<String>()
        for (error in listOf(null, EtaHistoryConflict(), IllegalStateException())) {
            etaRunAttempt(work = { if (error != null) throw error }, cancelled = { fail() },
                conflict = { events.add("conflict") }, failed = { events.add("failure") },
                finish = { events.add("finish") })
        }
        assertEquals(listOf("finish", "conflict", "finish", "failure", "finish"), events)
    }
}
