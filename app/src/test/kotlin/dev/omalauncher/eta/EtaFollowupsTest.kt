package dev.omalauncher.eta

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EtaFollowupsTest {
    private val session = UUID.randomUUID().toString()
    private val data = mutableMapOf<String, ByteArray>()
    private val history = listOf(EtaMessage("user", "first"))
    private val first = EtaQueuedMessage(id(), "one", listOf(EtaAttachment.Text("a.kt", "abc")))
    private val second = EtaQueuedMessage(id(), "two", emptyList(), etaQuote(listOf(EtaMessage("assistant", "a quote")), 0))
    private val last = EtaQueuedMessage(id(), "three", emptyList())

    private fun id() = UUID.randomUUID().toString()
    private fun storage(scope: String = "history.bin", fail: Boolean = false) =
        EtaDraftStorage(scope, data, { key, _ -> data[key] }, { key, bytes ->
            if (fail && key == "drafts-index.bin") throw IOException("Disk full")
            data[key] = bytes
        }, { data.remove(it) }, { data.keys.toList() })

    @Test fun queuedItemsKeepOrderQuotesAndFilesWithoutChangingTheNewDraft() {
        val sequence = listOf(first, second, last)
        val before = EtaDraft("unfinished", queued = first, following = listOf(second, last))
        storage().save(session, before)
        val reopened = requireNotNull(storage().load(session))
        assertEquals(before, reopened)
        assertEquals(sequence, reopened.messageQueue)
        assertEquals("unfinished", etaConsumeSentDraft(first.asDraft(), reopened).text)
        assertEquals(sequence, etaConsumeSentDraft(first.asDraft(), reopened).messageQueue)
        assertNull(storage("history-" + "0".repeat(64) + ".bin").load(session))
        assertNull(storage().load(id()))
        val reordered = sequence.moveFollowup(last, -1, null, history)
        assertEquals(listOf(first, last, second), reordered)
        val changed = before.copy(queued = last, following = listOf(first, second.copy(text = "changed")))
        storage().save(session, changed)
        assertEquals(changed, storage().load(session))
    }

    @Test fun aFailedSaveOrDuplicateIdKeepsTheLastGoodQueue() {
        val good = EtaDraft(queued = first, following = listOf(second))
        storage().save(session, good)
        assertThrows(IOException::class.java) { storage(fail = true).save(session, good.copy(queued = last)) }
        assertThrows(IllegalArgumentException::class.java) { storage().save(session, good.copy(queued = second)) }
        assertThrows(IllegalArgumentException::class.java) { storage().save(session, good.copy(queued = null)) }
        assertEquals(good, storage().load(session))
    }

    @Test fun offlineCodexDraftBindsTheProjectFocusAndAgentBeforeTheFirstThreadExists() {
        val codex = EtaLocalChat(agent = EtaConsoleAgent.Codex)
        val head = first.copy(delivery = EtaQueueDelivery.OnReconnect)
        storage().save(session, EtaDraft(localChat = codex, workspace = "/root/a", queued = head, following = listOf(second)))
        val reopened = requireNotNull(storage().load(session))
        assertEquals("/root/a", reopened.workspace)
        assertEquals(listOf(head, second), reopened.messageQueue)
        for (delivery in EtaQueueDelivery.entries) {
            val bound = EtaChatContextPolicy(null, reopened.localChat, head.copy(delivery = delivery))
            assertFalse(bound.replaceAgent)
            assertFalse(bound.changeWorkspace)
            assertFalse(bound.changeFocus)
        }
        val empty = EtaChatContextPolicy(null, codex, null)
        assertTrue(empty.replaceAgent)
        assertTrue(empty.changeWorkspace)
        assertTrue(empty.changeFocus)
        val started = EtaChatContextPolicy(session, codex.copy(threadId = id()), null)
        assertFalse(started.replaceAgent)
        assertFalse(started.changeWorkspace)
        assertTrue(started.changeFocus)
    }

    @Test fun cancellingAnOfflineFirstRequestDoesNotSendOrStrandItsFollowups() {
        val head = first.copy(delivery = EtaQueueDelivery.OnReconnect)
        val waiting = listOf(head, second, last)
        val reordered = waiting.moveFollowup(last, -1, null, emptyList())
        assertEquals(listOf(head, last, second), reordered)
        val removed = reordered.withoutFollowup(head, emptyList())
        storage().save(session, EtaDraft(queued = removed.first(), following = removed.drop(1)))
        val reopened = requireNotNull(storage().load(session)).messageQueue
        val next = reopened.first()
        assertEquals(last.id, next.id)
        assertTrue(next.stillPending(emptyList()))
        assertFalse(next.shouldSendOnReconnect(emptyList(), EtaNetworkStatus.Available, visible = true, canStart = true))
        assertFalse(next.followsQueuedTurn(null, null, EtaRunOutcome.Completed, visible = true))
        assertEquals(second, reopened.last())
    }

    @Test fun stoppingAReconnectBeforeTheWriterSlotRequiresManualSendAfterReopening() = runBlocking {
        val head = first.copy(delivery = EtaQueueDelivery.OnReconnect)
        val draft = EtaDraft("other draft", localChat = EtaLocalChat(), queued = head, following = listOf(second))
        storage().save(session, draft)
        val scheduler = EtaTaskScheduler { 1 }
        val writer = scheduler.submit(true)
        val waiting = scheduler.submit(true)
        var outcome = EtaRunOutcome.Failed
        val attempt = launch(start = CoroutineStart.UNDISPATCHED) {
            etaRunAttempt(work = { waiting.await(); fail("Cancelled request started") },
                cancelled = { outcome = EtaRunOutcome.Stopped }, conflict = { fail() }, failed = { fail() }, finish = {
                    val remaining = draft.messageQueue.afterQueuedRun(head.id, outcome)
                    val safe = requireNotNull(storage().load(session)).afterQueuedRun(head.id, outcome)
                    assertEquals(remaining, safe.messageQueue)
                    storage().save(session, safe)
                    scheduler.finish(waiting)
                })
        }
        attempt.cancel()
        scheduler.finish(writer)
        attempt.join()
        val reopened = requireNotNull(storage().load(session))
        val pending = requireNotNull(reopened.queued)
        assertFalse(pending.shouldSendOnReconnect(emptyList(), EtaNetworkStatus.Available, visible = true, canStart = true))
        assertTrue(pending.stillPending(emptyList()))
        assertEquals(draft.copy(queued = head.copy(delivery = EtaQueueDelivery.Manual)), reopened)
    }

    @Test fun onlyAStoppedReconnectWithoutAReceiptNeedsManualSend() {
        val head = first.copy(delivery = EtaQueueDelivery.OnReconnect)
        val queue = listOf(head, second)
        assertEquals(queue, queue.afterQueuedRun(second.id, EtaRunOutcome.Stopped))
        assertEquals(queue, queue.afterQueuedRun(null, EtaRunOutcome.Stopped))
        assertEquals(queue, queue.afterQueuedRun(head.id, EtaRunOutcome.Paused))
        val uncertain = listOf(head.copy(delivery = EtaQueueDelivery.VerifyDelivery), second)
        assertEquals(uncertain, uncertain.afterQueuedRun(head.id, EtaRunOutcome.Stopped))
        val saved = EtaDraft("last safe draft", queued = head, following = listOf(second))
        assertSame(saved, saved.afterQueuedRun(second.id, EtaRunOutcome.Stopped))
        val receipt = saved.copy(queued = uncertain.first())
        assertSame(receipt, receipt.afterQueuedRun(head.id, EtaRunOutcome.Stopped))
        assertEquals(saved.copy(queued = head.copy(delivery = EtaQueueDelivery.Manual)),
            saved.afterQueuedRun(head.id, EtaRunOutcome.Stopped))
    }

    @Test fun aLargeQueuePreservesJpegsAndNeverTruncatesOnOverflow() {
        val jpeg = ByteArray(340 * 1024).apply {
            this[0] = 0xff.toByte()
            this[1] = 0xd8.toByte()
            this[lastIndex - 1] = 0xff.toByte()
            this[lastIndex] = 0xd9.toByte()
        }
        val head = first.copy(delivery = EtaQueueDelivery.VerifyDelivery)
        val images = List(7) { EtaQueuedMessage(id(), "", listOf(EtaAttachment.Image("photo.jpg", jpeg))) }
        val before = EtaDraft(queued = head, following = images.take(5))
        storage().save(session, before)
        assertThrows(EtaHistoryFull::class.java) { storage().save(session, before.copy(following = images)) }
        assertThrows(IllegalArgumentException::class.java) {
            storage().save(session, before.copy(following = List(ETA_FOLLOWUP_LIMIT) { second.copy(id = id()) }))
        }
        val restored = requireNotNull(storage().load(session)).messageQueue
        assertEquals(before.messageQueue.map { it.id }, restored.map { it.id })
        assertFalse(restored.first().stillPending(history))
        for (item in restored.drop(1)) assertArrayEquals(jpeg, (item.attachments.single() as EtaAttachment.Image).jpeg)
    }

    @Test fun cannotLeapfrogAnActiveUnconfirmedOrDisconnectedDelivery() {
        for (delivery in EtaQueueDelivery.entries) {
            val head = first.copy(delivery = delivery)
            val group = listOf(head, second, last)
            val busy = if (delivery == EtaQueueDelivery.AfterRun) head.id else null
            assertEquals(group, group.moveFollowup(second, -1, busy, history))
            assertEquals(group, group.moveFollowup(head, 1, busy, history))
            assertEquals(listOf(head, last, second), group.moveFollowup(second, 1, busy, history))
        }
        val queue = listOf(first, second)
        assertEquals(queue, queue.moveFollowup(first, 1, null, history + EtaMessage("user", first.text, requestId = first.id)))
        assertEquals(queue, queue.moveFollowup(second.copy(text = "stale"), -1, null, history))
        assertEquals(queue, queue.moveFollowup(first, -1, null, history))
    }

    @Test fun chainOnlyFollowsSuccessfulVisibleTurnOrExplicitQueueDispatch() {
        assertTrue(second.followsQueuedTurn(first.id, first.id, EtaRunOutcome.Completed, true))
        assertTrue(second.followsQueuedTurn(null, null, EtaRunOutcome.Completed, true))
        assertFalse(second.followsQueuedTurn(first.id, null, EtaRunOutcome.Completed, true))
        assertFalse(second.followsQueuedTurn(first.id, first.id, EtaRunOutcome.Completed, false))
        assertFalse(second.followsQueuedTurn(second.id, second.id, EtaRunOutcome.Completed, true))
        for (outcome in EtaRunOutcome.entries.filterNot { it == EtaRunOutcome.Completed }) {
            assertFalse(second.followsQueuedTurn(first.id, first.id, outcome, true))
        }
    }
}
