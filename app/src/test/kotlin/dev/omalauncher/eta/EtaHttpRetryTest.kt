package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentModelRetry
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaHttpRetryTest {
    private fun limited(header: String? = null, body: String? = null) =
        etaHttpFailure(429, object : HttpURLConnection(URL("https://example.invalid")) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getHeaderField(name: String?) = if (name == "Retry-After") header else null
            override fun getErrorStream() = body?.byteInputStream()
        })

    @Test fun respectsRetryAfterAndKeepsTheExistingRetryBudget() = runBlocking {
        var attempts = 0
        val waits = mutableListOf<Long>()
        val retry = AgentModelRetry { waits += it }
        val error = runCatching {
            retry.complete(request = {
                attempts++
                throw limited("5")
            }, onText = {})
        }.exceptionOrNull()
        assertTrue(error is EtaHttpException)
        assertEquals(4, attempts)
        assertEquals(listOf(5000L, 5000L, 8000L), waits)
    }

    @Test fun temporaryCodeUsesBackoffWithoutAHeader() = runBlocking {
        val waits = mutableListOf<Long>()
        val answer = JSONObject()
        val actual = AgentModelRetry { waits += it }.complete(request = {
            if (waits.isEmpty()) throw limited(body = """{"error":{"code":"rate_limit_exceeded"}}""")
            answer
        }, onText = {})
        assertSame(answer, actual)
        assertEquals(listOf(2000L), waits)
    }

    @Test fun anElapsedHttpDateUsesBackoffAndADistantDateStops() {
        assertEquals(0L, limited("Sun, 06 Nov 1994 08:49:37 GMT").retryAfterMs)
        assertNull(limited("Thu, 01 Jan 2099 00:00:00 GMT").retryAfterMs)
    }

    @Test fun noRetryForQuotaUnknownErrorsOversizedBodiesOrExcessiveWaits() = runBlocking {
        for (error in listOf(
            limited(), limited(body = """{"error":{"message":"private"}}"""),
            limited("5", """{"error":{"code":"insufficient_quota","message":"private"}}"""),
            limited("2", """{"error":{"type":"usage_limit_reached"}}"""),
            limited("3", "x".repeat(8193)),
            limited("not a date"), limited("31"), limited("99999999999999999999"),
            limited("31", """{"error":{"code":"rate_limit_exceeded"}}"""),
        )) {
            val result = runCatching {
                AgentModelRetry { fail("Unexpected retry") }.complete(request = { throw error }, onText = {})
            }.exceptionOrNull()
            assertSame(error, result)
            assertEquals("Provider returned HTTP 429", error.message)
        }
    }

    @Test fun visibleTextOrSummaryPreventsReplay() = runBlocking {
        for (summary in listOf(false, true)) {
            val failure = limited("1")
            val result = runCatching {
                AgentModelRetry { fail("Unexpected retry") }.complete(request = { emit ->
                    if (!summary) emit("visible")
                    throw failure
                }, onText = {}, hasVisibleSummary = { summary })
            }.exceptionOrNull()
            assertSame(failure, result)
        }
    }

    @Test fun emptyResponseGetsOneRetryAndRefusalsOrTruncationNeverDo() = runBlocking {
        for ((failure, count) in listOf(
            emptyChatReply("stop", false) to 2, emptyChatReply("stop", true) to 1,
            emptyChatReply("content_filter", false) to 1, emptyChatReply("max_tokens", false) to 1,
            emptyChatReply("unknown", false) to 1,
        )) {
            var attempts = 0
            val result = runCatching {
                AgentModelRetry {}.complete(request = { attempts++; throw failure }, onText = {})
            }.exceptionOrNull()
            assertSame(failure, result)
            assertEquals(count, attempts)
        }
    }

    @Test fun droppedTransportAfterVisibleTextOrSummaryNeverReplaysTheRequest() = runBlocking {
        for (summary in listOf(false, true)) {
            var attempts = 0
            val failure = java.io.EOFException()
            val result = runCatching {
                AgentModelRetry {}.complete(request = { emit ->
                    attempts++
                    if (!summary) emit("visible")
                    throw failure
                }, onText = {}, hasVisibleSummary = { summary })
            }.exceptionOrNull()
            assertSame(failure, result)
            assertEquals(1, attempts)
        }
    }

    @Test fun cancellationDuringBackoffStopsTheNextRequest() = runBlocking {
        var attempts = 0
        val waiting = CompletableDeferred<Unit>()
        val job = launch {
            AgentModelRetry { waiting.complete(Unit); awaitCancellation() }.complete(request = {
                attempts++
                throw limited("4")
            }, onText = {})
        }
        withTimeout(3_000) { waiting.await() }
        job.cancelAndJoin()
        assertEquals(1, attempts)
    }
}
