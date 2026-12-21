package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaTaskFileChangesTest {
    private val project = "/root/example"
    private val access = EtaChangeAccess(project, EtaPrivacyPolicy(), emptyList(), true, true)
    private val prompt = EtaMessage("user", "Fix", requestId = "turn")
    private val edit = EtaFileUndoEntry("turn", "$project/a.txt", 1, "token", "old", "new", "token", "new", null)

    private fun report(body: String, status: EtaToolStatus = EtaToolStatus.Done) =
        EtaMessage("activity", "", journal = listOf(EtaToolCard("fileChange", status, body)))

    private fun check(path: String, state: EtaRecoveryFileState, sha: String? = null): EtaRecoveryCheck {
        val file = EtaRecoveryFile(path, sha)
        return EtaRecoveryCheck(EtaRecoveryStep("turn:tool", "fileChange", EtaToolStatus.Done, listOf(file)),
            listOf(EtaRecoveryFileCheck(file, state)))
    }

    @Test fun mergesReportsAndCheckedPathsWithSavedVersionsByTask() {
        val messages = listOf(prompt, report("add b.kt\nupdate a.txt\ndelete old.kt"),
            prompt.copy(liveClarification = true, requestId = null), report("update b.kt"))
        val checks = listOf(check(edit.name, EtaRecoveryFileState.Matches, etaRecoverySha256("new".toByteArray())),
            check("$project/unseen.txt", EtaRecoveryFileState.Missing))
        val rows = etaObservedChanges(messages, listOf(edit), checks, access).associateBy { it.path }
        assertEquals(4, rows.size)
        assertEquals(EtaFileOperation.Created, rows.getValue("$project/b.kt").operation)
        assertEquals(EtaFileOperation.Deleted, rows.getValue("$project/old.kt").operation)
        assertNull(rows.getValue("$project/old.kt").snapshot)
        assertEquals(EtaFileOperation.Changed, rows.getValue(edit.name).operation)
        assertEquals(edit, rows.getValue(edit.name).snapshot)
        assertEquals(EtaRecoveryFileState.Matches, rows.getValue(edit.name).state)
        assertEquals(EtaFileOperation.Reported, rows.getValue("$project/unseen.txt").operation)
    }

    @Test fun aLaterDeletionOrDifferentDigestCannotBorrowAnEarlierSnapshot() {
        val removed = etaObservedChanges(listOf(prompt, report("delete a.txt")), listOf(edit), emptyList(), access).single()
        assertEquals(EtaFileOperation.Deleted, removed.operation)
        assertNull(removed.snapshot)
        val later = check(edit.name, EtaRecoveryFileState.Matches, "f".repeat(64))
        assertNull(etaObservedChanges(listOf(prompt), listOf(edit), listOf(later), access).single().snapshot)
    }

    @Test fun aPreviousRequestCannotContributeChecksToAnotherTask() {
        val next = prompt.copy(requestId = "turn-next")
        val earlier = check(edit.name, EtaRecoveryFileState.Matches)
        assertTrue(etaObservedChanges(listOf(prompt, next), emptyList(), listOf(earlier), access).isEmpty())
    }

    @Test fun unrelatedRequestsFailedWritesAndSensitivePathsStaySeparate() {
        val messages = listOf(prompt, report("add a.txt"), report("delete a.txt", EtaToolStatus.Failed),
            prompt.copy(requestId = "other"), report("update a.txt\nadd ../../other\nadd .env\nadd /root/other/piece"),
            report("update src.kt → library.kt"), report("add " + "x".repeat(236)))
        val rows = etaObservedChanges(messages, emptyList(), emptyList(), access)
        assertEquals(EtaFileOperation.Created, rows.single { it.requestId == "turn" }.operation)
        val next = rows.filter { it.requestId == "other" }.associateBy { it.path }
        assertEquals(3, next.size)
        assertEquals(EtaFileOperation.Changed, next.getValue(edit.name).operation)
        assertEquals(EtaFileOperation.Deleted, next.getValue("$project/src.kt").operation)
        assertEquals(EtaFileOperation.Created, next.getValue("$project/library.kt").operation)
    }

    @Test fun onlyTheOriginalAccountOrLocalChatCanOwnAnEdit() {
        val user = EtaConfig("first", "model")
        val key = user.conversationKey
        val rows = listOf(prompt.copy(providerProfileKey = key, providerOrigin = user.provider))
        assertTrue(etaOwnsFileTask(rows, "turn", null, user.copy(model = "other").conversationKey))
        assertFalse(etaOwnsFileTask(rows, "turn", null, user.copy(apiKey = "other").conversationKey))
        assertFalse(etaOwnsFileTask(rows, "turn", EtaConsoleAgent.Codex, null))
        assertFalse(etaOwnsFileTask(rows, "missing", null, key))
        assertFalse(etaOwnsFileTask(rows, "turn", null, null))
        assertFalse(etaOwnsFileTask(rows + prompt.copy(recoveryContinuation = true), "turn", null, key))
        assertTrue(etaOwnsFileTask(listOf(prompt), "turn", EtaConsoleAgent.Codex, null))
        assertFalse(etaOwnsFileTask(listOf(prompt), "turn", null, key))
    }

    @Test fun undoRequiresCurrentAccessAndTheSameWorkspaceWithoutExposingSecrets() {
        val widget = edit.copy(name = "clock.owl")
        fun disabled(tool: String) = access.copy(policy = EtaPrivacyPolicy(EtaPrivacyProfile.Custom, setOf(tool)))
        assertTrue(access.mayWrite(edit))
        assertTrue(access.mayWrite(widget))
        assertFalse(access.copy(writable = false).mayWrite(edit))
        assertFalse(access.copy(workspace = "/root/other").mayWrite(edit))
        assertFalse(access.copy(linuxRunning = false).mayWrite(edit))
        assertTrue(access.copy(linuxRunning = false).mayWrite(widget))
        assertFalse(disabled("owl_write").mayWrite(widget))
        assertFalse(disabled("arch_write_file").mayWrite(edit))
        assertFalse(disabled("arch_read_file").mayRead(edit))
        assertFalse(disabled("owl_read").mayRead(widget))
        assertFalse(access.copy(credentials = listOf(EtaConfig("old", "model"))).mayRead(edit))
        assertFalse(edit.copy(currentToken = "other").canUndoInGroup)
        assertFalse(edit.copy(mismatch = EtaHistoryMismatch.Modified).canUndoInGroup)
    }
}
