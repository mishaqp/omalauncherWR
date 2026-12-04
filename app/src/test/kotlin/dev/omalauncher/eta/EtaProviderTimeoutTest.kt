package dev.omalauncher.eta

import java.io.ByteArrayInputStream
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaProviderTimeoutTest {
    @Test fun onlyExplicitPageWorkOrHighEffortImagesGetTheLongerProviderRound() {
        val short = etaProviderBudget(false, false, EtaReasoningEffort.HIGH)
        assertEquals(180_000L, short.absoluteMs)
        assertEquals(60_000, short.readTimeoutMs)
        assertEquals(short, etaProviderBudget(false, true, EtaReasoningEffort.MEDIUM))
        val longer = etaProviderBudget(true, false, null)
        assertEquals(480_000L, longer.absoluteMs)
        assertEquals(180_000L, longer.idleMs)
        assertEquals(180_000, longer.readTimeoutMs)
        assertEquals(longer, etaProviderBudget(false, true, EtaReasoningEffort.XHIGH))
    }

    @Test fun activeWorkSurvivesItsIdleDeadlineAndSilenceGetsATypedTimeout() = runBlocking {
        val budget = EtaProviderBudget(4000, 170, 170)
        val answer = budget.run {
            repeat(8) {
                delay(35)
                etaProviderProgress()
            }
            "done"
        }
        assertEquals("done", answer)
        assertTrue(runCatching { budget.run { delay(600); "late" } }.exceptionOrNull() is EtaProviderTimeout)
    }

    @Test fun wallDeadlineStillLimitsActiveStreamsAndPreservesUserCancellation() = runBlocking {
        val budget = EtaProviderBudget(190, 130, 130)
        assertTrue(runCatching { budget.run { repeat(40) { delay(20); etaProviderProgress() }; "late" } }.exceptionOrNull() is EtaProviderTimeout)
        val outer = runCatching { withTimeout(20) { budget.run { delay(500); "late" } } }.exceptionOrNull()
        assertTrue(outer is CancellationException)
        val net = runCatching { budget.run<String> { throw SocketTimeoutException() } }.exceptionOrNull()
        assertTrue(net is EtaProviderTimeout)
        assertTrue(net?.cause is SocketTimeoutException)
    }

    @Test fun structuredRefusalsInBothProtocolsVetoFollowThroughEvenWithSeparateText() = runBlocking {
        val promise = "I will create a new home page."
        val chat = JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", "stop")
            .put("delta", JSONObject().put("content", promise).put("refusal", "refused"))))
        val chatMessage = readEtaTurn(ByteArrayInputStream("data: $chat\n\n".toByteArray())) {}
        assertTrue(chatMessage.getBoolean("refusal"))
        val response = JSONObject().put("status", "completed").put("output", JSONArray().put(
            JSONObject().put("type", "message").put("role", "assistant").put("content", JSONArray()
                .put(JSONObject().put("type", "refusal").put("refusal", promise)))))
        val completed = JSONObject().put("type", "response.completed").put("response", response)
        val codex = readEtaCodexResponse(ByteArrayInputStream("data: $completed\n\n".toByteArray())) {}
        assertTrue(codex.getBoolean("refusal"))
    }
}
