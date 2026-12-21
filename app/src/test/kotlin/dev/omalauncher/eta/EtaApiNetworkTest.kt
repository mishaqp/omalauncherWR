package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentModelRetry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.SocketException
import java.net.URI
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaApiNetworkTest {
    private val status = MutableStateFlow(EtaNetworkStatus.Offline)
    private val enabled = MutableStateFlow(true)
    private val transitions = mutableListOf<Boolean>()
    private val waiting = Channel<Unit>(Channel.UNLIMITED)
    private val parked = mutableListOf<Boolean>()
    private val connectivity = object : EtaNetworkMonitor {
        override fun current(requireValidated: Boolean): EtaNetworkStatus {
            assertTrue(requireValidated)
            return status.value
        }

        override suspend fun awaitConnection(requireValidated: Boolean) {
            assertTrue(requireValidated)
            waiting.send(Unit)
            status.first { it == EtaNetworkStatus.Available }
        }
    }
    private val policy = etaApiContinuity(connectivity, enabled) { transitions.add(it) }

    @Test fun offlineBeforeFirstSendParksWithoutCountingAnAttemptAndChecksAgainAfterRejoining() = runBlocking {
        var requests = 0
        var joins = 0
        val control = EtaApiControl(continuity = policy, onPark = parked::add, onDeferred = { fail() },
            awaitSlot = { if (++joins == 1) status.value = EtaNetworkStatus.Offline })
        withTimeout(3_000) {
            val run = async { control.request { ++requests } }
            repeat(2) {
                waiting.receive()
                assertEquals(0, requests)
                status.value = EtaNetworkStatus.Available
            }
            assertEquals(1, run.await())
        }
        assertEquals(listOf(true, false, true, false), transitions)
        assertEquals(transitions, parked)
    }

    @Test fun cancellationOrOptOutBeforeSendingReleasesTheObserverWithoutDispatching() = runBlocking {
        for (cancel in listOf(false, true)) {
            enabled.value = true
            val control = EtaApiControl(continuity = policy, onPark = parked::add)
            withTimeout(3_000) {
                val run = async { control.request { fail("Unexpected send") } }
                waiting.receive()
                if (cancel) run.cancelAndJoin() else {
                    enabled.value = false
                    assertTrue(runCatching { run.await() }.exceptionOrNull() is CancellationException)
                }
            }
        }
        assertEquals(listOf(true, false, true, false), transitions)
        assertEquals(transitions, parked)
    }

    @Test fun changingRecipientWhileWaitingCancelsBeforeSendingAnyData() = runBlocking {
        var valid = true
        val control = EtaApiControl(continuity = policy, recipientCurrent = { valid })
        withTimeout(3_000) {
            val run = async { control.request { fail("Changed recipient") } }
            waiting.receive()
            valid = false
            status.value = EtaNetworkStatus.Available
            assertTrue(runCatching { run.await() }.exceptionOrNull() is CancellationException)
        }
        assertEquals(listOf(true, false), transitions)
    }

    @Test fun steeringAnOfflineRequestDiscardsTheOldAttempt() = runBlocking {
        val control = EtaApiControl(continuity = policy)
        withTimeout(3_000) {
            val run = async { control.request { fail("Stale request") } }
            waiting.receive()
            assertTrue(control.steer(EtaLocalSteerRequest("new", "corrected")))
            assertNull(run.await())
            assertEquals("corrected", control.pending?.text)
        }
        assertEquals(listOf(true, false), transitions)
    }

    @Test fun aChangedProjectDoesNotResumeAnOldRequest() = runBlocking {
        val control = EtaApiControl(continuity = policy, projectInputsChanged = { true })
        withTimeout(3_000) {
            val run = async { control.request { fail("Stale inputs") } }
            waiting.receive()
            status.value = EtaNetworkStatus.Available
            assertNull(run.await())
        }
        assertTrue(control.takeStaleInputs())
    }

    @Test fun localEndpointsAndBoundedRequestsDoNotWaitForAndroidValidation() = runBlocking {
        val local = etaApiContinuity(null, enabled) { fail() }
        assertEquals("local", EtaApiControl(continuity = local).request { "local" })
        enabled.value = false
        assertEquals("bounded", EtaApiControl(continuity = policy).request { "bounded" })
        assertTrue(transitions.isEmpty())
    }

    @Test fun everyBackoffRechecksTheRecipientBeforeRetrying() = runBlocking {
        for (unlimited in listOf(true, false)) {
            var valid = true
            var requests = 0
            val control = EtaApiControl(recipientCurrent = { valid },
                continuity = EtaContinuity({ unlimited }) { valid = false; true })
            val error = runCatching {
                control.request {
                    AgentModelRetry { valid = false }.complete(control = control, request = {
                        requests++
                        throw EOFException()
                    }, onText = {})
                }
            }.exceptionOrNull()
            assertTrue(error is CancellationException)
            assertEquals(1, requests)
        }
    }

    @Test fun wrappedTransportDisconnectsAreDistinctFromAuthenticationAndProtocolErrors() = runBlocking {
        val disconnected = listOf(IOException("Premature EOF"), ProtocolException("unexpected end of stream"),
            IOException("unexpected end of stream on https://example.invalid"), SSLException(SocketException("reset")))
        val terminal = listOf(SSLHandshakeException("handshake").apply { initCause(EOFException()) },
            SSLException("certificate rejected"), ProtocolException("invalid chunk"), IOException("invalid response"))
        for (failure in disconnected + terminal) {
            var count = 0
            val control = EtaApiControl(continuity = EtaContinuity({ true }) { true })
            val outcome = runCatching {
                control.request {
                    AgentModelRetry().complete(control = control, request = {
                        if (++count == 1) throw failure
                        JSONObject()
                    }, onText = {})
                }
            }
            assertEquals(failure.toString(), failure in disconnected, outcome.isSuccess)
            assertEquals(if (failure in disconnected) 2 else 1, count)
        }
    }

    @Test fun boundedRequestsRetryRecognizedDisconnectsOnlyBeforeVisibleOutput() = runBlocking {
        val failures = listOf(ProtocolException("unexpected end of stream"), IOException("Premature EOF"),
            SSLException(SocketException("reset")), EtaResponseFailure(EtaDiagnosticsIssue.StreamInterrupted, "interrupted"))
        for (failure in failures) {
            val waits = mutableListOf<Long>()
            val issues = mutableListOf<EtaDiagnosticsIssue>()
            var attempts = 0
            val error = runCatching {
                AgentModelRetry { waits += it }.complete(request = {
                    attempts++
                    throw failure
                }, onText = {}, onRetry = { retry, _ -> issues += EtaDiagnosticsIssue.fromProviderFailure(retry) })
            }.exceptionOrNull()
            assertSame(failure, error)
            assertEquals(4, attempts)
            assertEquals(listOf(2000L, 4000L, 8000L), waits)
            assertEquals(List(3) { EtaDiagnosticsIssue.StreamInterrupted }, issues)
            for (summary in listOf(false, true)) {
                val stopped = runCatching {
                    AgentModelRetry { fail("Unexpected retry") }.complete(request = { emit ->
                        if (!summary) emit("visible")
                        throw failure
                    }, onText = {}, hasVisibleSummary = { summary })
                }.exceptionOrNull()
                assertSame(failure, stopped)
            }
        }
    }

    private fun droppedStream(body: String, onRead: Boolean = false) = object : ByteArrayInputStream(body.toByteArray()) {
        override fun read(bytes: ByteArray, offset: Int, len: Int): Int {
            val count = super.read(bytes, offset, len)
            if (count < 0 && onRead) throw SocketException("read failed")
            return count
        }

        override fun close() {
            throw SocketException("close failed")
        }
    }

    @Test fun losingTheConnectionAfterCompletionDoesNotResendTheRequest() = runBlocking {
        val chat = """data: {"choices":[{"delta":{"content":"done"},"finish_reason":"stop"}]}"""
        val codex = """data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"done"}]}]}}"""
        val json = """{"choices":[{"message":{"role":"assistant","content":"done"},"finish_reason":"stop"}]}"""
        assertEquals("done", readEtaChatResponse(droppedStream("$chat\n\n"), "text/event-stream") {}.getString("content"))
        assertEquals("done", readEtaCodexResponse(droppedStream("$codex\n\n")) {}.getString("content"))
        assertEquals("done", readEtaChatResponse(droppedStream(json), "application/json") {}.getString("content"))
    }

    @Test fun aDisconnectAfterRefusalNeverAuthorizesARetry() = runBlocking {
        val chat = """data: {"choices":[{"delta":{"refusal":"No"}}]}"""
        val codex = """data: {"type":"response.refusal.delta","delta":"No"}"""
        val codexItem = """data: {"type":"response.output_item.done","output_index":0,"item":{"type":"message","role":"assistant","content":[{"type":"refusal","refusal":"No"}]}}"""
        val codexPart = """data: {"type":"response.content_part.added","output_index":0,"content_index":0,"part":{"type":"refusal","refusal":""}}"""
        val added = codexItem.replace("output_item.done", "output_item.added")
        for (frame in listOf(chat, codex, codexItem, codexPart, added)) {
            val stream = droppedStream("$frame\n\n", onRead = true)
            val error = runCatching {
                if (frame == chat) readEtaChatResponse(stream, "text/event-stream") {} else readEtaCodexResponse(stream) {}
            }.exceptionOrNull()
            assertEquals(EtaDiagnosticsIssue.ProviderRejected, (error as? EtaResponseFailure)?.issue)
        }
    }

    @Test fun onlyAnUnterminatedCodexEventCountsAsAnInterruptedStream() = runBlocking {
        val cut = """data: {"type":"response.output_text.delta","delta":"part"""
        val dropped = runCatching { readEtaCodexResponse(cut.byteInputStream()) {} }.exceptionOrNull()
        val malformed = runCatching { readEtaCodexResponse("$cut\n\n".byteInputStream()) {} }.exceptionOrNull()
        assertEquals(EtaDiagnosticsIssue.StreamInterrupted, (dropped as? EtaResponseFailure)?.issue)
        assertTrue(malformed is org.json.JSONException)
    }

    @Test fun anInterruptedSessionRefreshDoesNotReplayTheSubmittedToken() = runBlocking {
        var sends = 0
        val http = EtaCodexHttp { url ->
            object : HttpURLConnection(URI(url).toURL()) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getOutputStream() = ByteArrayOutputStream().also { sends++ }
                override fun getResponseCode(): Int = throw SocketException("reset")
            }
        }
        val provider = EtaCodexProvider(EtaCodexAuth(http))
        val session = EtaCodexSession("account", "subject", "old", "refresh", 1)
        val config = EtaConfig("", "test", EtaProviderId.CODEX, session)
        val control = EtaApiControl(continuity = EtaContinuity({ true }) { fail("Unexpected retry"); false })
        val error = runCatching {
            control.request {
                AgentModelRetry().complete(control = control, request = { output ->
                    provider.complete(config, JSONArray(), JSONArray(), output)
                }, onText = {})
            }
        }.exceptionOrNull()
        assertTrue(error is EtaCodexAuthException)
        assertEquals(1, sends)
    }
}
