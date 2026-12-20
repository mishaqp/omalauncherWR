package dev.omalauncher.eta

import java.io.IOException
import java.util.UUID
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
