package dev.omalauncher.eta

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EtaReplyAutosaveTest {
    private val id = "11111111-2222-4333-8444-555555555555"
    private val other = "11111111-2222-4333-8444-555555555556"
    private val account = EtaConfig("first", "model").conversationKey
    private val another = EtaConfig("second", "model").conversationKey
    private val rows = listOf(EtaMessage("user", "Request", requestId = id))
    private val files = mutableMapOf<String, String>()
    private var failCommit = false

    private fun open(target: String = "history.bin") = EtaConversationArchive(target,
        { name, limit -> files[name]?.also { require(it.encodeToByteArray().size <= limit) } },
        { name, text ->
            if (failCommit && name.startsWith("index-")) throw IOException("Storage unavailable")
            files[name] = text
        },
        { name -> files.remove(name) })

    @Test fun reloadRetainsVisibleTextOutsideProviderHistoryAndCannotResendIt() {
        val store = open()
        val version = store.save(id, null, rows, inFlight = true, profileKey = account).revision!!
        store.setRunStep(id, version, EtaSavedStep("arch_run", true))
        assertTrue(store.savePartial(id, version, account, "Ответ на русском 🌙"))
        val restored = open().history(id)
        assertEquals("Ответ на русском 🌙", restored.partialReply)
        assertTrue(restored.inFlight)
        assertEquals(version, restored.revision)
        assertEquals(EtaSavedStep("arch_run", true), restored.lastStep)
        assertEquals(rows, restored.messages)
        assertNull(restored.retry)
        assertNull(open("other.bin").history(id).partialReply)
        assertFalse(store.savePartial(id, version, another, "wrong account"))
        assertFalse(store.savePartial(other, version, account, "wrong chat"))
        assertEquals("Ответ на русском 🌙", open().history(id).partialReply)
    }

    @Test fun obsoleteOrDamagedWritesNeverReplaceTheCommittedTurn() {
        val store = open()
        val first = store.save(id, null, rows, inFlight = true, profileKey = account).revision!!
        assertTrue(store.savePartial(id, first, account, "A".repeat(ETA_REPLY_LIMIT - 1) + "🌙"))
        assertEquals(ETA_REPLY_LIMIT - 1, open().history(id).partialReply!!.length)
        val old = files.entries.single { it.key.startsWith("partial-") }.toPair()
        failCommit = true
        assertThrows(IOException::class.java) { store.save(id, first, rows, inFlight = true) }
        assertNotNull(open().history(id).partialReply)
        failCommit = false
        val second = store.save(id, first, rows, inFlight = true).revision!!
        assertFalse(store.savePartial(id, first, account, "late"))
        assertFalse(files.containsKey(old.first))
        files[old.first] = old.second
        assertNull(open().history(id).partialReply)
        files[old.first] = "{"
        assertEquals(rows, open().history(id).messages)
        assertNull(open().history(id).partialReply)
        assertTrue(store.savePartial(id, second, account, "new"))
        assertTrue(store.finishRun(id, second))
        assertFalse(store.savePartial(id, second, account, "late"))
        assertNull(open().history(id).partialReply)
        assertFalse(files.containsKey(old.first))
    }

    @Test fun resettingAStreamDiscardsOnlyThatAttemptBeforeRetrying() {
        val store = open()
        val first = store.save(id, null, rows, inFlight = true, profileKey = account).revision!!
        store.savePartial(id, first, account, "first")
        store.clearPartial(id, first, another)
        assertEquals("first", open().history(id).partialReply)
        store.clearPartial(id, first, account)
        assertNull(open().history(id).partialReply)
        val second = store.save(id, first, rows, inFlight = true).revision!!
        store.savePartial(id, second, account, "second")
        store.clearPartial(id, first, account)
        assertEquals("second", open().history(id).partialReply)
    }

    @Test fun deletionAndDeferredRetryAreExclusiveWithRecovery() {
        val store = open()
        val first = store.save(id, null, rows, inFlight = true, profileKey = account).revision!!
        val token = EtaDeferredRetry(id, id, 1000, 2000)
        store.setRetry(id, first, token)
        assertFalse(store.savePartial(id, first, account, "unaccepted"))
        store.takeRetry(id, first, token)
        assertTrue(store.savePartial(id, first, account, "started"))
        store.save(id, first, emptyList())
        assertFalse(store.savePartial(id, first, account, "late"))
        assertFalse(files.keys.any { it.startsWith("partial-") })
    }

    @Test fun burstsCoalesceAndStopDoesNotWaitForAnIdleTimer() = runBlocking {
        val writes = mutableListOf<Pair<String, String>>()
        val saved = CompletableDeferred<Unit>()
        val writer = EtaReplyAutosave(this, 10) { version, text ->
            writes.add(version to text)
            saved.complete(Unit)
        }
        writer.offer(null, "unbound")
        writer.offer(id, "old")
        writer.offer(other, "latest")
        withTimeout(3_000) { saved.await() }
        writer.offer(other, "completed")
        writer.stop()
        assertEquals(listOf(other to "latest"), writes)
    }
}
