package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaHistoryTest {
    @Test
    fun keepsRecentChatMessagesAndNoRawToolRows() {
        val turns = (1..24).flatMap { index ->
            listOf(EtaMessage("user", "prompt $index"), EtaMessage("assistant", "reply $index"))
        }
        val history = retainEtaHistory(turns + EtaMessage("tool", "private raw data"))

        assertEquals(40, history.size)
        assertEquals(EtaMessage("user", "prompt 5"), history.first())
        assertEquals(EtaMessage("assistant", "reply 24"), history.last())
        assertFalse(history.any { it.text.contains("private raw data") })
    }

    @Test
    fun boundsLongHistoryAndKeepsACompleteRecentTurn() {
        val turns = (1..12).flatMap { index ->
            listOf(EtaMessage("user", "$index" + "u".repeat(16_000)), EtaMessage("assistant", "$index" + "a".repeat(16_000)))
        }
        val history = retainEtaHistory(turns)

        assertEquals("user", history.first().role)
        assertEquals("assistant", history.last().role)
        assertTrue(history.last().text.startsWith("12"))
        assertTrue(history.sumOf { it.text.length } <= 64 * 1024)
    }

    @Test
    fun redactsOnlyTheConfiguredKeyFromPersistedText() {
        assertEquals("abc [redacted] def", redactEtaKey("abc sk-or-v1-key def", "sk-or-v1-key"))
        assertEquals("ask", redactEtaKey("ask", ""))
    }
}
