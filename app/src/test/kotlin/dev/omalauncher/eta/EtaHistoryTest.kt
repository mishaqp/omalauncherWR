package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaHistoryTest {
    @Test
    fun keepsEveryDisplayMessageAndNoRawToolRows() {
        val turns = (1..24).flatMap { index ->
            listOf(EtaMessage("user", "prompt $index"), EtaMessage("assistant", "reply $index"))
        }
        val history = etaDisplayHistory(turns + EtaMessage("tool", "private raw data"))

        assertEquals(48, history.size)
        assertEquals(EtaMessage("user", "prompt 1"), history.first())
        assertEquals(EtaMessage("assistant", "reply 24"), history.last())
        assertFalse(history.any { it.text.contains("private raw data") })
    }

    @Test
    fun boundsLongHistoryAndKeepsACompleteRecentTurn() {
        val turns = (1..12).flatMap { index ->
            listOf(EtaMessage("user", "$index" + "u".repeat(16_000)), EtaMessage("assistant", "$index" + "a".repeat(16_000)))
        }
        val history = retainEtaTranscript(turns)

        assertEquals("user", history.first().role)
        assertEquals("assistant", history.last().role)
        assertTrue(history.last().text.startsWith("12"))
        assertTrue(history.sumOf { it.text.length } <= 160 * 1024)
    }

    @Test
    fun keepsLatestWideReplyWhenAnOversizedRecentTurnDropsRawRows() {
        val request = EtaMessage("user", "Detailed answer please")
        val reply = EtaMessage("assistant", "A".repeat(ETA_CLI_REPLY_LIMIT))
        val journal = EtaMessage("activity", "", journal = listOf(EtaToolCard("Work", EtaToolStatus.Done)))
        val rows = listOf(request) + List(105) { EtaMessage("tool", "raw") } + listOf(reply, journal)

        assertEquals(listOf(request, reply, journal), retainEtaTranscript(rows))
    }

    @Test
    fun redactsOnlyTheConfiguredKeyFromPersistedText() {
        assertEquals("abc [redacted] def", redactEtaKey("abc sk-or-v1-key def", "sk-or-v1-key"))
        assertEquals("ask", redactEtaKey("ask", ""))
    }
}
