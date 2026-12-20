package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaRecallTest {
    private val account = "CUSTOM#" + "1".repeat(64)
    private val key = account + ":" + "f".repeat(64)
    private val thread = EtaHistorySnapshot("rev", listOf(
        EtaMessage("tool", "private result"),
        EtaMessage("assistant", "a ".repeat(600) + "result after long message", providerProfileKey = key),
        EtaMessage("user", "result", recoveryContinuation = true),
    ), profileKey = key)

    @Test fun anUnsentQuoteBindsTheRecipientEvenInAnEmptyChat() {
        val quote = thread.recall(account, "result").single()
        assertFalse(EtaChatContextPolicy(null, null, null, quote).replaceAgent)
        assertFalse(EtaChatContextPolicy(null, EtaLocalChat(), null, quote).replaceAgent)
        assertTrue(EtaChatContextPolicy(null, null, null).replaceAgent)
    }

    @Test fun quoteIsBoundedToVisibleTextNearMatch() {
        val quote = thread.recall(account, "result").single()
        assertTrue("result after" in quote.excerpt)
        assertTrue(quote.excerpt.length <= 800)
        assertEquals(1, quote.messageIndex)
        assertFalse("private" in quote.promptWith("hello"))
        assertTrue(thread.recall(account, " ").isEmpty())
    }

    @Test fun refusesForeignUnknownLiveOrMixedOwners() {
        assertTrue(thread.recall("other", "result").isEmpty())
        assertTrue(thread.copy(profileKey = null).recall(account, "result").isEmpty())
        assertTrue(thread.copy(inFlight = true).recall(account, "result").isEmpty())
        val mixed = thread.messages + EtaMessage("user", "secret", providerProfileKey = key.replace('1','2'))
        assertTrue(thread.copy(messages = mixed).recall(account, "result").isEmpty())
        val console = thread.copy(localCodex = EtaLocalChat())
        assertTrue(console.recall(account, "result").isEmpty())
        assertTrue(console.recall("console:Codex:$account", "result").isNotEmpty())
        assertTrue(console.copy(profileKey = null).recall("console:Codex:", "result").isEmpty())
    }
}
