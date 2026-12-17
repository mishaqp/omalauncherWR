package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaStepCommandTest {
    @Test fun onlyKnownCommandWordsReachActivityLabels() {
        assertEquals("git status --short", etaStepCommand("git status --short"))
        assertEquals("curl …", etaStepCommand("curl -H 'Authorization: secret' https://example.org"))
        assertEquals("ls -la …", etaStepCommand("ls -la /private/account"))
        assertEquals("git …", etaStepCommand("git status\ncat secrets"))
        assertNull(etaStepCommand("/private/run"))
        assertNull(etaStepCommand("SECRET=private command"))
    }

    @Test fun commandPreviewIsTransientAndDoesNotChangeStoredJournalFormat() {
        val card = EtaToolCard("arch_run", EtaToolStatus.Done, "ok", commandLabel = "git status")
        assertEquals(card.commandLabel, boundEtaRunJournal(listOf(card)).single().commandLabel)
        val journal = encodeEtaRunJournal(listOf(card))
        assertFalse(journal.toString().contains("git status"))
        val restored = decodeEtaRunJournal(journal).single()
        assertNull(restored.commandLabel)
        assertEquals("ok", restored.activityOutput())
    }
}
