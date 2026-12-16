package dev.omalauncher.eta

import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaDraftTest {
    private val id = "11111111-2222-4333-8444-555555555555"
    private val second = "22222222-2222-4333-8444-555555555555"
    private val target = "history-${"a".repeat(64)}.bin"
    private val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 0xff.toByte(), 0xd9.toByte())

    private class Files {
        val lock = Any()
        val contents = mutableMapOf<String, ByteArray>()
        val reads = mutableListOf<String>()
        var failNextIndexWrite = false

        fun open(scope: String = "history.bin") = EtaDraftStorage(scope, lock,
            { name, limit ->
                reads += name
                contents[name]?.also { require(it.size <= limit) }
            },
            { name, bytes ->
                if (name == "drafts-index.bin" && failNextIndexWrite) {
                    failNextIndexWrite = false
                    throw IOException("Simulated index write failure")
                }
                contents[name] = bytes
            },
            { contents.remove(it) },
            { contents.keys.toList() },
        )
    }

    @Test
    fun anEmptyDraftPreservesTheChoiceToExcludeAnInterruptedPhoto() {
        val files = Files()
        val image = EtaAttachment.Image("screen.jpg", jpeg)
        val history = listOf(EtaMessage("user", "Inspect", attachmentNames = listOf(image.name), imageAttachmentNames = listOf(image.name)))
        for (choice in listOf(false, true)) {
            files.open().save(id, EtaDraft(referenceOverride = choice))
            val reopened = requireNotNull(files.open().load(id))
            assertEquals(choice, reopened.referenceOverride)
            val preview = etaDraftFiles(reopened, history, listOf(image), interrupted = true, canAttachImages = true)
            val wire = etaAttachmentMessage("Continue", preview.items, EtaProviderId.CODEX)
            assertEquals(choice, preview.includesReference)
            assertEquals(choice, wire.toString().contains("data:image/"))
        }
    }

    @Test
    fun persistentRootStaysInTheConfirmedDraftUntilRevoked() {
        val files = Files()
        val grant = EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always)
        val local = EtaLocalChat(agent = EtaConsoleAgent.Qwen)
        files.open().save(id, EtaDraft(localChat = grant.applyTo(local)))
        val reopened = files.open().load(id)!!.localChat!!
        assertEquals(grant, reopened.savedAccess)
        assertNull(files.open().load(second))
        files.open().save(id, EtaDraft(localChat = EtaAccessGrant().applyTo(reopened)))
        assertEquals(EtaAccessGrant(), files.open().load(id)!!.localChat!!.savedAccess)
    }

    @Test
    fun reopenedDraftRestoresPendingFilesEditableSourceAndConsoleChoices() {
        val files = Files()
        val original = byteArrayOf(2, 4, 6, 8)
        val strokes = listOf(EtaImageStroke(listOf(EtaImagePoint(0.25f, 0.75f), EtaImagePoint(1f, 0f))))
        val notes = EtaAttachment.Text("notes.md", "Full attachment contents\nЗаметки\n")
        val image = EtaAttachment.Image("screen.jpg", jpeg, EtaImageEditSource(original, strokes))
        val saved = EtaDraft(" Keep my line breaks\n\n", listOf(notes, image), "OPENAI:gpt-5.3",
            EtaLocalChat(second, EtaConsoleAgent.Qwen, restoreCliPermissions = true, fullArchAccess = true,
                settings = EtaConsoleSettings("qwen3", "high", "fast")), EtaWorkspace.WIDGETS, referenceOverride = false)
        files.open().save(id, saved)

        val read = requireNotNull(files.open().load(id))
        assertEquals(saved.copy(attachments = emptyList()), read.copy(attachments = emptyList()))
        assertEquals(notes, read.attachments.first())
        val restored = read.attachments[1] as EtaAttachment.Image
        assertEquals(image.name, restored.name)
        assertArrayEquals(jpeg, restored.jpeg)
        val source = requireNotNull(restored.editSource)
        assertArrayEquals(original, source.bytes)
        assertEquals(strokes, source.strokes)
    }

    @Test
    fun summariesReadOnlyIndexAndShowNewestDraftsForOneTarget() {
        val files = Files()
        files.open().save(id, EtaDraft("First"))
        files.open().save(second, EtaDraft(attachments = listOf(EtaAttachment.Image("screen.jpg", jpeg))))
        files.open(target).save(id, EtaDraft("Other target"))
        val reader = files.open()
        files.reads.clear()

        assertEquals(listOf(EtaConversationSummary(second, "", "screen.jpg"), EtaConversationSummary(id, "", "First")),
            reader.conversations())
        assertEquals(listOf("drafts-index.bin"), files.reads)
        assertEquals("Other target", files.open(target).load(id)?.text)
        assertNull(files.open(target).load(second))
        reader.save(id, EtaDraft("Updated"))
        assertEquals(listOf(id, second), reader.conversations().map(EtaConversationSummary::id))
        reader.save(id, null)
        assertNull(reader.load(id))
        assertEquals("Other target", files.open(target).load(id)?.text)
    }

    @Test
    fun keepsBakedJpegWhenOriginalExceedsDurableEditLimit() {
        val files = Files()
        val image = EtaAttachment.Image("screen.jpg", jpeg, EtaImageEditSource(ByteArray(ETA_DRAFT_EDIT_SOURCE_LIMIT + 1)))
        files.open().save(id, EtaDraft(attachments = listOf(image)))

        val restored = files.open().load(id)?.attachments?.single() as EtaAttachment.Image
        assertArrayEquals(jpeg, restored.jpeg)
        assertNull(restored.editSource)
    }

    @Test
    fun queuedMessageAndNewComposerTextReopenWithIndependentFiles() {
        val files = Files()
        val notes = EtaAttachment.Text("notes.md", "Queued file")
        val quote = requireNotNull(etaQuote(listOf(EtaMessage("assistant", "Quoted source")), 0))
        val followUp = EtaQueuedMessage(second, "Queued request", listOf(notes), quote)
        val draft = EtaDraft("Separate draft", listOf(EtaAttachment.Text("new.md", "A different file")),
            queued = followUp, quote = quote.copy(excerpt = "New quote"))
        files.open().save(id, draft)

        assertEquals(draft, files.open().load(id))
        assertEquals("Separate draft", files.open().conversations().single().preview)
        files.open().save(id, EtaDraft(queued = followUp))
        assertEquals("Queued request", files.open().conversations().single().preview)
        assertEquals(followUp, files.open().load(id)?.queued)
    }

    @Test
    fun aCheckpointedOrOrphanedQueueIsNeverReopenedAsAnUnsentMessage() {
        val queued = EtaQueuedMessage(second, "Do it", emptyList())
        val unrelated = EtaMessage("user", "Do it", requestId = id)
        assertTrue(!queued.stillPending(emptyList()))
        assertTrue(queued.stillPending(listOf(unrelated)))
        assertTrue(!queued.stillPending(listOf(unrelated, unrelated.copy(requestId = second))))
    }

    @Test
    fun anOfflineFirstMessageRestoresTheSameRequestWithItsFilesAndQuote() {
        val files = Files()
        val quote = requireNotNull(etaQuote(listOf(EtaMessage("assistant", "Quoted source")), 0))
        val queued = EtaQueuedMessage(second, "Wait for the connection", listOf(EtaAttachment.Text("notes.md", "Full notes")),
            quote, EtaQueueDelivery.OnReconnect)
        files.open().save(id, EtaDraft("Another draft", localChat = EtaLocalChat(), queued = queued))

        val restored = requireNotNull(files.open().load(id)?.queued)
        assertEquals(queued, restored)
        assertTrue(restored.shouldSendOnReconnect(emptyList(), EtaNetworkStatus.Available, visible = true, canStart = true))
        assertTrue(!restored.shouldSendOnReconnect(emptyList(), EtaNetworkStatus.Offline, visible = true, canStart = true))
        assertTrue(!restored.shouldSendOnReconnect(emptyList(), EtaNetworkStatus.Unknown, visible = true, canStart = true))
        assertTrue(!restored.shouldSendOnReconnect(emptyList(), EtaNetworkStatus.Available, visible = false, canStart = true))
        assertTrue(!restored.shouldSendOnReconnect(emptyList(), EtaNetworkStatus.Available, visible = true, canStart = false))
        assertTrue(!restored.shouldFollowRun(null, EtaRunOutcome.Completed, visible = true))
    }

    @Test
    fun anExistingQueueDoesNotBecomeAnAutomaticReconnectSendAfterUpdating() {
        val files = Files()
        val previous = EtaQueuedMessage(second, "Queued before the update", emptyList())
        files.open().save(id, EtaDraft(queued = previous))
        val body = files.contents.keys.single { it.startsWith("body-") }
        files.contents[body] = files.contents.getValue(body).toString(Charsets.ISO_8859_1).replace("\"v\":3", "\"v\":2")
            .toByteArray(Charsets.ISO_8859_1)

        val restored = requireNotNull(files.open().load(id)?.queued)
        assertEquals(previous, restored)
        assertTrue(!restored.shouldSendOnReconnect(listOf(EtaMessage("user", "Earlier turn")),
            EtaNetworkStatus.Available, visible = true, canStart = true))
        assertTrue(restored.shouldFollowRun(null, EtaRunOutcome.Completed, visible = true))
    }

    @Test
    fun aReconnectAttemptOrMatchingCheckpointRequiresReviewEvenAfterRestart() {
        val files = Files()
        val queued = EtaQueuedMessage(second, "Do it", emptyList(), delivery = EtaQueueDelivery.OnReconnect)
        val sent = EtaMessage("user", queued.text, requestId = queued.id)
        assertTrue(!queued.shouldSendOnReconnect(listOf(sent), EtaNetworkStatus.Available, visible = true, canStart = true))

        val attempted = queued.copy(delivery = EtaQueueDelivery.VerifyDelivery)
        files.open().save(id, EtaDraft(queued = attempted))
        val restored = requireNotNull(files.open().load(id)?.queued)
        val compacted = listOf(EtaMessage("user", "Unrelated request", requestId = id))
        assertEquals(attempted, restored)
        assertTrue(!restored.stillPending(compacted))
        assertTrue(!restored.shouldSendOnReconnect(emptyList(), EtaNetworkStatus.Available, visible = true, canStart = true))
        assertTrue(!restored.shouldFollowRun(null, EtaRunOutcome.Completed, visible = true))
    }

    @Test
    fun onlyTheRunThatReceivedTheQueueMayAutomaticallySendItAfterVisibleSuccess() {
        val queued = EtaQueuedMessage(second, "My next task", emptyList())
        assertTrue(queued.shouldFollowRun(null, EtaRunOutcome.Completed, visible = true))
        assertTrue(!queued.shouldFollowRun(null, EtaRunOutcome.Completed, visible = false))
        assertTrue(!queued.shouldFollowRun(null, EtaRunOutcome.Stopped, visible = true))
        assertTrue(!queued.shouldFollowRun(null, EtaRunOutcome.Failed, visible = true))
        assertTrue(!queued.shouldFollowRun(second, EtaRunOutcome.Completed, visible = true))
        assertTrue(queued.shouldFollowRun(id, EtaRunOutcome.Completed, visible = true))
    }

    @Test
    fun failedIndexUpdateKeepsPreviousDraftAndLeavesNoStagedBody() {
        val files = Files()
        val writer = files.open()
        val original = EtaDraft("original", referenceOverride = true)
        writer.save(id, original)
        val before = files.contents.keys.toSet()
        files.failNextIndexWrite = true

        assertThrows(IOException::class.java) { writer.save(id, EtaDraft("changed")) }
        assertEquals(original, files.open().load(id))
        assertEquals(before, files.contents.keys)
        files.failNextIndexWrite = true
        assertThrows(IOException::class.java) { writer.save(id, null) }
        assertEquals(original, files.open().load(id))
    }

    @Test
    fun damagedDraftCannotBeMistakenForAnEmptyComposerDuringRecovery() {
        val files = Files()
        val storage = files.open()
        val value = EtaDraft("Keep me", queued = EtaQueuedMessage(second, "Next step", emptyList()))
        storage.save(id, value)
        val filename = files.contents.keys.single { it.startsWith("body-") }
        val bytes = files.contents.remove(filename)!!
        val damaged = etaReadChatPart { storage.load(id) }
        assertTrue(damaged.isFailure)
        assertEquals(id, storage.conversations().single().id)
        files.contents[filename] = bytes
        assertEquals(value, etaReadChatPart { storage.load(id) }.getOrThrow())
        assertNull(etaReadChatPart { storage.load(second) }.getOrThrow())
    }

    @Test
    fun clearingAnUnusedConsoleDraftFreesOneSlotWithoutEvictingOtherChats() {
        val storage = Files().open()
        val ids = List(ETA_DRAFT_LIMIT) { UUID(0, it.toLong()).toString() }
        val emptyChat = EtaDraft(localChat = EtaLocalChat(agent = EtaConsoleAgent.Codex))
        ids.forEach { storage.save(it, emptyChat) }
        val next = EtaDraft("Unsent text")
        val failure = assertThrows(EtaHistoryFull::class.java) { storage.save(id, next) }
        assertTrue(failure.draftLimit)
        storage.save(ids.first(), null)
        storage.save(id, next)
        assertEquals(next, storage.load(id))
        ids.drop(1).forEach { assertEquals(emptyChat, storage.load(it)) }
    }

    @Test
    fun draftLimitDoesNotEvictDraftsAndUpdatesAtCapacityStillWork() {
        val files = Files()
        val ids = List(ETA_DRAFT_LIMIT) { UUID(0, it.toLong()).toString() }
        val stores = listOf(files.open(), files.open(target))
        ids.forEachIndexed { index, chat -> stores[index % stores.size].save(chat, EtaDraft("Draft $index")) }

        assertThrows(EtaHistoryFull::class.java) { stores.first().save(id, EtaDraft("New draft")) }
        ids.forEachIndexed { index, chat -> assertEquals("Draft $index", stores[index % stores.size].load(chat)?.text) }
        stores.first().save(ids.first(), EtaDraft("Updated"))
        assertEquals("Updated", files.open().load(ids.first())?.text)
        assertTrue(stores.sumOf { it.conversations().size } == ETA_DRAFT_LIMIT)
        stores.first().save(ids.first(), null)
        stores.last().save(id, EtaDraft("Now there is room"))
        assertNotNull(files.open(target).load(id))
    }
}
