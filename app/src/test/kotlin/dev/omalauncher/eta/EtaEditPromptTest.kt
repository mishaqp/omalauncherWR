package dev.omalauncher.eta

import java.io.IOException
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class EtaEditPromptTest {
    private val source = UUID.randomUUID().toString()
    private val child = UUID.randomUUID().toString()
    private val saved = mutableMapOf<String, String>()
    private val buffers = mutableMapOf<String, ByteArray>()
    private var failHistory = false
    private val archive = EtaConversationArchive("history.bin", { key, _ -> saved[key] }, { key, body ->
        if (failHistory && key == "index-history.bin") throw IOException("History write failed")
        saved[key] = body
    }, { saved.remove(it) })
    private val drafts get() = EtaDraftStorage("history.bin", buffers, { key, _ -> buffers[key] },
        { key, value -> buffers[key] = value }, { buffers.remove(it) }, { buffers.keys.toList() })
    private val profile = EtaConfig("one", "test", EtaProviderId.OPENAI).conversationKey
    private val start = EtaMessage("user", "Start", requestId = source, artifactTurnId = source)
    private val reply = EtaMessage("assistant", "Done", providerMessage = "private", providerOrigin = EtaProviderId.OPENAI,
        providerProfileKey = profile)
    private val prompt = EtaMessage("user", "  Rewrite\nthis.  ", attachmentNames = listOf("private.md"), requestId = child,
        quote = etaQuote(listOf(start), 0), artifactTurnId = child)
    private val rows = listOf(start, EtaMessage("tool", "private"), reply, prompt, EtaMessage("assistant", "Later"))

    @Test fun editingCopiesOnlyEarlierPlainMessagesAndLeavesOriginalQueueAndDraftIntact() {
        val revision = archive.save(source, null, rows, profileKey = profile, initialWorkspace = "/root/example").revision!!
        val original = archive.history(source)
        val previous = EtaDraft("Unrelated draft", queued = EtaQueuedMessage(child, "Later", emptyList()))
        drafts.save(source, previous)
        archive.branchConversation(source, child, revision, 2, profile, null, prompt, "Edited", editDrafts = drafts)
        val copy = archive.history(child)
        assertEquals(listOf(EtaMessage("user", "Start"), EtaMessage("assistant", "Done")), copy.messages)
        assertEquals("/root/example", copy.workspace)
        assertEquals(profile, copy.profileKey)
        assertFalse(copy.inFlight)
        assertNull(copy.retry)
        assertEquals(EtaDraft(prompt.text, profileKey = profile, workspace = "/root/example"), drafts.load(child))
        assertEquals("Edited", archive.conversations().first { it.id == child }.title)
        drafts.save(child, EtaDraft("Revised only here"))
        assertEquals(previous, drafts.load(source))
        assertEquals(original, archive.history(source))
    }

    @Test fun editingTheFirstPromptRestoresAnAccountBoundDraftWithoutInventingHistory() {
        val revision = archive.save(source, null, rows, profileKey = profile, initialWorkspace = "/root/example").revision!!
        archive.branchConversation(source, child, revision, 0, profile, null, start, editDrafts = drafts)
        assertEquals(EtaHistorySnapshot(), archive.history(child))
        assertEquals(EtaDraft(start.text, profileKey = profile, workspace = "/root/example"), drafts.load(child))
        assertEquals(listOf(source), archive.conversations().map { it.id })
        assertEquals(child, drafts.conversations().single().id)
    }

    @Test fun aLocalEditNeverReusesAThreadAccessOrTheEditedPromptInItsBrief() {
        val local = EtaLocalChat(threadId = source, settings = EtaConsoleSettings(model = "local"),
            restoreCliPermissions = true, savedPolicy = EtaAccessMode.Android)
        val revision = archive.save(source, null, listOf(start, prompt), localCodex = local).revision!!
        val clean = EtaLocalChat(settings = local.settings)
        archive.branchConversation(source, child, revision, 0, null, local.agent, start, editDrafts = drafts)
        assertEquals(EtaDraft(start.text, localChat = clean), drafts.load(child))
        val later = UUID.randomUUID().toString()
        archive.branchConversation(source, later, revision, 1, null, local.agent, prompt, editDrafts = drafts)
        val copy = archive.history(later)
        assertEquals(clean, copy.localCodex)
        assertEquals(listOf(EtaMessage("user", "Start")), etaDisplayHistory(copy.messages))
        assertFalse(copy.messages.any { "Rewrite" in it.text })
        assertEquals(EtaDraft(prompt.text, localChat = clean), drafts.load(later))
        assertEquals(local, archive.history(source).localCodex)
    }

    @Test fun changedAndUnfinishedPromptsAndForeignRecipientsNeverCreateAnEdit() {
        val pending = archive.save(source, null, rows, profileKey = profile, inFlight = true).revision!!
        fun edit(revision: String, key: String, index: Int, row: EtaMessage) {
            archive.branchConversation(source, child, revision, index, key, null, row, editDrafts = drafts)
        }
        assertThrows(EtaHistoryConflict::class.java) { edit(pending, profile, 2, prompt) }
        val revision = archive.save(source, pending, rows, profileKey = profile).revision!!
        assertThrows(EtaHistoryConflict::class.java) { edit(pending, profile, 2, prompt) }
        assertThrows(EtaHistoryConflict::class.java) { edit(revision, profile, 2, prompt.copy(text = "Different")) }
        assertThrows(EtaHistoryConflict::class.java) { edit(revision, profile, 1, EtaMessage("assistant", "Done")) }
        for (other in listOf(EtaConfig("two", "test", EtaProviderId.OPENAI), EtaConfig("one", "test", EtaProviderId.OPENROUTER))) {
            assertThrows(EtaHistoryConflict::class.java) { edit(revision, other.conversationKey, 2, prompt) }
        }
        assertNull(drafts.load(child))
        assertNull(archive.history(child).revision)
    }

    @Test fun failedOrConflictingWritesLeaveNoExtraHistoryOrOverwrittenDraft() {
        val revision = archive.save(source, null, rows, profileKey = profile).revision!!
        fun edit() = archive.branchConversation(source, child, revision, 2, profile, null, prompt, editDrafts = drafts)
        failHistory = true
        assertThrows(IOException::class.java) { edit() }
        assertNull(drafts.load(child))
        failHistory = false
        val other = EtaDraft("Keep this")
        drafts.save(child, other)
        assertThrows(EtaHistoryConflict::class.java) { edit() }
        assertEquals(other, drafts.load(child))
        drafts.save(child, null)
        repeat(ETA_DRAFT_LIMIT) { drafts.save(UUID.randomUUID().toString(), other) }
        assertTrue(assertThrows(EtaHistoryFull::class.java) { edit() }.draftLimit)
        assertNull(archive.history(child).revision)
        assertEquals(ETA_DRAFT_LIMIT, drafts.conversations().size)
    }

    @Test fun hiddenRequestsActivityAndAttachmentsNeverBecomeDraftInstructions() {
        val operation = EtaMessage("assistant", "", "private tool call", EtaProviderId.OPENAI, providerProfileKey = profile)
        val activity = EtaMessage("activity", "", journal = listOf(EtaToolCard("arch_run", EtaToolStatus.Done, "private")))
        val upload = start.copy(text = "", attachmentNames = listOf("credentials.txt"))
        val transcript = listOf(start, operation, EtaMessage("tool", "private output"), activity, reply, prompt, upload)
        val revision = archive.save(source, null, transcript, profileKey = profile).revision!!
        for ((index, row) in listOf(1 to activity, 4 to upload)) {
            assertThrows(EtaHistoryConflict::class.java) {
                archive.branchConversation(source, child, revision, index, profile, null, row, editDrafts = drafts)
            }
        }
        archive.branchConversation(source, child, revision, 3, profile, null, prompt, editDrafts = drafts)
        assertEquals(EtaDraft(prompt.text, profileKey = profile), drafts.load(child))
        assertEquals(listOf(EtaMessage("user", "Start"), EtaMessage("assistant", "Done")), archive.history(child).messages)
    }

    @Test fun editingTheFirstPromptCannotOverwriteAnExistingHistory() {
        val revision = archive.save(source, null, rows, profileKey = profile).revision!!
        archive.save(child, null, listOf(start), profileKey = profile)
        val existing = archive.history(child)
        assertThrows(EtaHistoryConflict::class.java) {
            archive.branchConversation(source, child, revision, 0, profile, null, start, editDrafts = drafts)
        }
        assertNull(drafts.load(child))
        assertEquals(existing, archive.history(child))
    }
}
