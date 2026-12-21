package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaToolResultViewTest {
    @Test fun consoleCategoriesAndLegacyCommandTextStayHidden() {
        for (detail in listOf("read", "cat /root/private", "verify", "command", "unknown")) {
            assertNull(EtaToolCard("commandExecution", EtaToolStatus.Done, detail).resultView())
        }
        assertNull(EtaToolCard("mcpToolCall", EtaToolStatus.Done, "write").resultView())
        val changes = EtaToolCard("fileChange", EtaToolStatus.Done, "add A.owl\nupdate B.owl → C.owl\ndelete D.owl")
        val view = requireNotNull(changes.resultView())
        assertEquals(listOf("+", "~", "−"), view.files.map { it.marker })
        assertEquals(listOf("A.owl", "B.owl → C.owl", "D.owl"), view.files.map { it.path })
        assertEquals(changes.text, view.details)
        assertFalse(requireNotNull(changes.copy(text = "edited A.owl").resultView()).hasSummary)
    }

    @Test fun archivedCheckUsesReportedExitCodeAndKeepsBothEndsOfOutput() {
        val summary = "exitCode = 17\nfirst\n…\nlast\nstderr\nfailed"
        val check = EtaToolCard("arch_run", EtaToolStatus.Failed, summary, toolId = "arch-" + "a".repeat(24))
        val stored = decodeEtaRunJournal(encodeEtaRunJournal(listOf(check))).single()
        val view = requireNotNull(stored.resultView())
        assertEquals(17, view.exitCode)
        assertEquals("first\n…\nlast\nstderr\nfailed", view.output)
        assertEquals(summary, view.details)
        assertTrue(view.shortened)
        assertNull(stored.copy(name = "owl_read").resultView()?.exitCode)
        assertNull(stored.copy(toolId = null).resultView()?.exitCode)
    }

    @Test fun apiReceiptsKeepSeparateOutputAndErrorAndRedactAfterDecoding() {
        val key = "test-key"
        val receipt = """{"exitCode":3,"stdout":"test-key","stderr":"test-\u006bey","stdoutTruncated":true}"""
        val card = EtaToolCard("arch_run", EtaToolStatus.Failed, receipt)
        val view = requireNotNull(card.resultView(listOf(EtaConfig(key, "model"))))
        assertEquals(3, view.exitCode)
        assertTrue(view.shortened)
        assertEquals("[redacted]", view.output)
        assertEquals("[redacted]", view.error)
        assertFalse(key in view.details)
        assertFalse(key in view.toString())
        val incomplete = receipt.dropLast(4)
        val short = requireNotNull(card.copy(text = incomplete).resultView())
        assertFalse(short.hasSummary)
        assertEquals(incomplete, short.details)
        assertFalse(requireNotNull(card.copy(name = "mcpToolCall").resultView()).hasSummary)
    }

    @Test fun timeoutAndFileReceiptsStayDistinctFromSuccessClaims() {
        val run = EtaToolCard("arch_run", EtaToolStatus.Failed, """{"exitCode":null,"timedOut":true}""")
        val view = requireNotNull(run.resultView())
        assertTrue(view.timedOut)
        assertNull(view.exitCode)
        val write = EtaToolCard("arch_write_file", EtaToolStatus.Failed, """{"exitCode":0,"verified":false}""")
        assertEquals(false, write.resultView()?.verified)
        val owl = EtaToolCard("owl_write", EtaToolStatus.Done, """{"file":"Clock.owl","status":"compiled_and_saved"}""")
        assertEquals("Clock.owl", owl.resultView()?.compiled)
        assertNull(owl.copy(status = EtaToolStatus.Failed).resultView()?.compiled)
    }

    @Test fun onlyCompletedWritesOpenChangesForTheirOwnTask() {
        val entry = EtaFileUndoEntry("a", "Clock.owl", 1, "token", "before", "after", "token", "after", null)
        val all = listOf(entry, entry.copy(requestId = "b", name = "Other.owl"))
        assertEquals(listOf(entry), etaChangesForTask(all, "a"))
        assertTrue(etaChangesForTask(all, "c").isEmpty())
        assertEquals(all, etaChangesForTask(all, null))
        for (name in listOf("arch_write_file", "fileChange", "owl_write")) {
            val card = EtaToolCard(name, EtaToolStatus.Done)
            assertTrue(card.canInspectChanges("a"))
            assertFalse(card.canInspectChanges(null))
            assertFalse(card.copy(status = EtaToolStatus.Running).canInspectChanges("a"))
            assertFalse(card.copy(status = EtaToolStatus.Failed).canInspectChanges("a"))
        }
        assertFalse(EtaToolCard("arch_read_file", EtaToolStatus.Done).canInspectChanges("a"))
    }
}
