package dev.omalauncher.eta

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EtaTokenUsageTest {
    private suspend fun reply(usage: String) = readEtaChatResponse(
        """{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}],"usage":$usage}"""
            .byteInputStream(), "application/json") {}

    @Test fun rejectedTotalsCannotContributeCountsToALaterReport() = runBlocking {
        val first = reply("""{"total_tokens":-1,"prompt_tokens":12,"completion_tokens":4}""")
        val next = reply("""{"total_tokens":42}""")
        assertEquals("ok", first.getString("content"))
        assertFalse(first.has(ETA_TOKENS))
        assertEquals(42L, next.getLong(ETA_TOKENS))
        assertTrue(listOf(first, next).mapNotNull { it.tokenBreakdown() }.isEmpty())
    }

    @Test fun countsMustFitTheirOwnTotalBeforeReportsAreCombined() = runBlocking {
        val first = reply("""{"total_tokens":10,"input_tokens":8,"output_tokens":5}""")
        val next = reply("""{"total_tokens":20,"input_tokens":9,"output_tokens":3}""")
        assertEquals(10L, first.getLong(ETA_TOKENS))
        assertEquals(EtaTokenBreakdown(9, 3, null), next.tokenBreakdown())
        assertNull(first.tokenBreakdown())
    }
}
