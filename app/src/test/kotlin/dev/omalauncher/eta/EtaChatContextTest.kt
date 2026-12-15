package dev.omalauncher.eta

import dev.omalauncher.R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaChatContextTest {
    @Test fun attachingAReferenceOnlyNeedsTheLatestUserInTheActiveContext() {
        val original = EtaMessage("user", "Photo", attachmentNames = listOf("photo.png"))
        val question = EtaMessage("user", "Yes", liveClarification = true)
        val answer = EtaMessage("assistant", "Done")
        val history = object : AbstractList<EtaMessage>() {
            override val size = 100_000
            override fun get(index: Int): EtaMessage = when (index) {
                size - 1 -> answer
                size - 2 -> question
                size - 3 -> original
                else -> error("Looked beyond the latest request")
            }
        }
        assertSame(original, etaLatestReferenceUser(history))
        assertNull(etaLatestReferenceUser(emptyList()))
        for (brief in listOf("Summary", "")) {
            val before = listOf(original, EtaMessage(ETA_CONTEXT_BRIEF_ROLE, brief), question, answer)
            assertNull(etaLatestReferenceUser(before))
            assertSame(original, etaLatestReferenceUser(before + original))
        }
    }

    @Test fun automaticCompactionNeedsFreshHighUsageAndAnIdleCompletedChat() {
        fun EtaCodexContext.shouldStart(fresh: Boolean = true, idle: Boolean = true, visible: Boolean = true,
            pending: Boolean = false, outcome: EtaRunOutcome = EtaRunOutcome.Completed) =
            shouldCompact(fresh, idle, visible, pending, outcome)
        val high = EtaCodexContext().observe(85)
        assertTrue(high.shouldStart())
        assertFalse(high.shouldStart(fresh = false))
        assertFalse(high.shouldStart(idle = false))
        assertFalse(high.shouldStart(visible = false))
        assertFalse(high.shouldStart(pending = true))
        assertFalse(high.shouldStart(outcome = EtaRunOutcome.Failed))
        assertFalse(high.shouldStart(outcome = EtaRunOutcome.Paused))
        assertFalse(high.observe(84).shouldStart())
        assertFalse(high.observe(null).shouldStart())
        val attempted = high.copy(attempted = true)
        assertFalse(attempted.observe(97).shouldStart())
        assertTrue(attempted.observe(52).observe(90).shouldStart())
    }

    private val id = "39b30ee1-5efe-4814-9a9d-cdba37b59009"
    private val thread = "0fbd558d-6716-4182-9669-d1b1fb2c2dfe"
    private val initial = listOf(EtaMessage("user", "Original task"),
        EtaMessage("assistant", "Original answer", providerMessage = "{\"role\":\"assistant\",\"content\":\"hidden history\"}"))

    private fun archive(): EtaConversationArchive {
        val files = mutableMapOf<String, String>()
        return EtaConversationArchive("history.bin", { name, _ -> files[name] },
            { name, text -> files[name] = text }, { name -> files.remove(name) })
    }

    @Test
    fun codexCompactionCanBeReopenedWhileEditingIsLockedEvenWithoutALocalBrief() {
        assertNull(etaContextActionTitle(canCompact = false, hasBrief = false, hasCodexStatus = false))
        assertEquals(R.string.eta_context_brief, etaContextActionTitle(false, true, false))
        assertEquals(R.string.eta_context_compact, etaContextActionTitle(true, false, false))
        assertEquals(R.string.eta_context_compact, etaContextActionTitle(false, false, true))
        assertEquals(R.string.eta_context_compact, etaContextActionTitle(false, true, true))
    }

    @Test
    fun compactingPreservesAllMessagesAndStartsTheCliWithAShorterContext() {
        val archive = archive()
        val local = EtaLocalChat(threadId = thread, agent = EtaConsoleAgent.Qwen,
            settings = EtaConsoleSettings(model = "model"))
        val first = archive.save(id, null, initial, initialWorkspace = "/root/project", localCodex = local)
        val compact = archive.compactContext(id, first.revision, "Approved summary")
        val restored = archive.history(id)
        assertNotEquals(first.revision, restored.revision)
        assertEquals(compact.revision, restored.revision)
        assertEquals("/root/project", restored.workspace)
        assertEquals(local.copy(threadId = null), restored.localCodex)
        assertEquals(initial.map(EtaMessage::text), etaDisplayHistory(restored.messages).map(EtaMessage::text))
        val next = EtaMessage("user", "Continue this work")
        val window = etaContextWindow(restored.messages + next)
        assertEquals("Approved summary", window.brief)
        assertEquals(listOf(next), window.rows)
        assertFalse(window.rows.any { it.providerMessage?.contains("hidden history") == true })
    }

    @Test
    fun anInFlightTurnCannotBeCompacted() {
        val archive = archive()
        val first = archive.save(id, null, initial, inFlight = true)
        assertThrows(EtaHistoryConflict::class.java) { archive.compactContext(id, first.revision, "summary") }
        assertEquals(initial, archive.history(id).messages)
        assertTrue(archive.history(id).inFlight)
    }

    @Test
    fun aBriefAndAHandoffCanBePreparedLocallyWithoutChangingSourceChat() {
        val labels = EtaBriefLabels("Goal", "Older context", "Recent", "Files")
        val secret = "private-example-token"
        val history = initial + EtaMessage("user", "Look at report.md", attachmentNames = listOf("report.md"))
        val proposal = etaPrepareChatBrief(history, labels, "Working on $secret") { it.replace(secret, "[redacted]") }
        assertTrue(proposal.contains("Original task"))
        assertTrue(proposal.contains("report.md"))
        assertFalse(proposal.contains(secret))
        val attached = EtaAttachment.Text("notes.txt", "Selected")
        val seed = EtaHandoffChoice(console = EtaConsoleAgent.Codex).seed("/root/project", proposal, listOf(attached))
        assertEquals("/root/project", seed.workspace)
        assertNull(seed.localChat?.threadId)
        assertFalse(seed.localChat!!.fullArchAccess)
        assertEquals(proposal, seed.initialDraft?.text)
        assertSame(attached, seed.initialDraft?.attachments?.single())
        assertFalse(seed.restoreLegacyDraft)
        assertNull(etaContextWindow(history).brief)
    }

    @Test
    fun recoveryKeepsEachLogicalRequestSeparateAndConfirmsExpectedContent() {
        val stale = EtaRecoveryStep("$thread:a:1", "arch_write_file", EtaToolStatus.Done)
        val current = EtaRecoveryStep("$id:b:1", "arch_write_file", EtaToolStatus.Running)
        val history = listOf(EtaMessage("user", "Change a file", requestId = id),
            EtaMessage("user", "clarification", liveClarification = true))
        assertEquals(listOf(current), etaRecoveryForRequest(listOf(stale, current), etaLastRequestKey(history)))
        val write = etaExpectedWrite(JSONObject().put("path", "file.txt").put("cwd", "sub").put("text", "Hello"))
        assertNotNull(write)
        assertEquals(EtaRecoveryFile("/root/project/sub/file.txt", etaRecoverySha256("Hello".toByteArray())),
            write?.recoveryFile("/root/project"))
        assertNull(write?.recoveryFile("/root/another/../project"))
        assertNull(etaExpectedWrite(JSONObject().put("path", "../secrets").put("text", "Hello")))
    }

    @Test
    fun requestIdentityAndContextMarkersSurviveArchiveReads() {
        val archive = archive()
        val row = initial.first().copy(requestId = id)
        val save = archive.save(id, null, listOf(row, initial.last()), inFlight = true)
        archive.setRunStep(id, save.revision, EtaSavedStep("write", completed = true))
        val next = archive.save(id, save.revision, listOf(row, initial.last(),
            EtaMessage("user", "Unrelated task", requestId = thread)), inFlight = true, resetStep = true)
        val snapshot = archive.history(id)
        assertEquals(next.revision, snapshot.revision)
        assertEquals(thread, etaLastRequestKey(snapshot.messages))
        assertNull(snapshot.lastStep)
    }
}
