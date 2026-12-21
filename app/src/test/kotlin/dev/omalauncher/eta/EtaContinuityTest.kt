package dev.omalauncher.eta

import java.io.EOFException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaContinuityTest {
    @Test fun changingTheRecipientBetweenAnAnswerAndAToolStopsAllFurtherWork() = runBlocking {
        var connected = true
        val control = EtaApiControl(recipientCurrent = { connected })
        assertEquals("response", control.request { "response" })
        connected = false
        var dispatched = false
        val tool = runCatching { control.tool { dispatched = true } }.exceptionOrNull()
        val next = runCatching { control.request { dispatched = true; "another" } }.exceptionOrNull()
        assertTrue(tool is kotlinx.coroutines.CancellationException)
        assertTrue(next is kotlinx.coroutines.CancellationException)
        assertFalse(dispatched)
    }

    @Test fun replacingAnOwlOnADifferentPageChangesTheRetryTarget() {
        fun desk(file: String, stamp: Long = 4L) = etaRetryTargets("main", 1, listOf(1, 2), emptyMap(),
            { page -> if (page == 2) listOf(dev.omalauncher.widgets.WidgetItem(
                dev.omalauncher.widgets.WidgetSpec(java.io.File(file), "Clock", 2, 0, null, stamp = stamp))) else emptyList() },
            { null })
        assertEquals(desk("clock.owl"), desk("clock.owl"))
        assertNotEquals(desk("clock.owl"), desk("weather.owl"))
        assertNotEquals(desk("clock.owl"), desk("clock.owl", 5))
        assertFalse(desk("clock.owl").contains("clock"))
    }

    @Test fun waitingForASlotCannotOutliveRetryConsent() {
        val grant = EtaDeferredRetry("a", "b", 100, 300, "one")
        fun allowed(epoch: String? = "a", page: String? = "one", visible: Boolean = true,
            root: Boolean = false, locked: Boolean = false, now: Long = 320) =
            grant.permitsDispatch(epoch, page, visible, root, locked, now)
        assertTrue(allowed())
        assertFalse(allowed(epoch = null))
        assertFalse(allowed(epoch = "new"))
        assertFalse(allowed(page = "two"))
        assertFalse(allowed(page = null))
        assertFalse(allowed(visible = false))
        assertFalse(allowed(root = true))
        assertFalse(allowed(locked = true))
        assertFalse(allowed(now = 299))
        assertFalse(allowed(now = 86_400_101))
    }

    private val saved = "1737e80a-7285-49c7-aec9-485abc5adff1"
    private val config = EtaConfig("", "test/codex", EtaProviderId.CODEX, EtaCodexSession("account", "subject", "test-token", "test-refresh", Long.MAX_VALUE))
    private val waits = mutableListOf<Long>()
    private val parks = mutableListOf<Boolean>()
    private val retries = mutableListOf<EtaDiagnosticsIssue>()
    private val calls = mutableListOf<String>()
    private val seen = mutableListOf<JSONArray>()
    private var history = emptyList<EtaMessage>()
    private var enabled = true
    private var waiting: suspend (Long) -> Boolean = { true }
    private val continuity = EtaContinuity({ enabled }) { waits += it; waiting(it) }
    private val markers = mutableListOf<Long?>()
    private val control = EtaApiControl(onPark = { parks += it }, continuity = continuity, onDeferred = { markers += it })
    private val tools = object : EtaTools {
        override val specs = listOf(EtaToolSpec("arch_run", "test", JSONObject()))
        override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
            calls.add(arguments.getString("command"))
            return EtaToolResult("receipt-unique")
        }
    }

    private fun text(body: String, reason: String = "stop") = JSONObject().put("finish_reason", reason).put("content", body)

    private fun operation() = JSONObject().put("finish_reason", "tool_calls").put("tool_calls", JSONArray().put(
        JSONObject().put("id", "task-1").put("type", "function").put("function",
            JSONObject().put("name", "arch_run").put("arguments", """{"command":"once"}"""))))

    private suspend fun runTurn(answer: suspend (Int, suspend (String) -> Unit) -> JSONObject): String {
        val provider = EtaProvider { _, input, _, emit ->
            seen += JSONArray(input.toString())
            answer(seen.size, emit)
        }
        return EtaAgent(tools, "test", provider).run(config, emptyList(), "Test a task", "",
            control = control, onTranscript = { history = it }) {
            if (it is EtaEvent.Progress && it.retry != null) retries += requireNotNull(it.retry)
        }
    }

    @Test fun onlyExplicitRejectionsBeforeAnyOutputGetARecoveryMarker() = runBlocking {
        val answer = runTurn { n, emit ->
            when (n) {
                1 -> throw EtaHttpException(503)
                2 -> throw SocketTimeoutException()
                3 -> { emit("started"); throw EtaHttpException(503) }
                else -> text("done")
            }
        }
        assertEquals("done", answer)
        assertEquals(listOf(2000L, null), markers)
        assertEquals(3, waits.size)
    }

    @Test fun aLaterRejectionDoesNotMakeAStartedStreamSafeToRestore() = runBlocking {
        val answer = runTurn { n, emit ->
            when (n) {
                1 -> { emit("partial"); throw EOFException() }
                2 -> throw EtaHttpException(503)
                else -> text("done")
            }
        }
        assertEquals("done", answer)
        assertTrue(markers.isEmpty())
    }

    @Test fun pausingDuringBackoffWithdrawsTheTicketWithoutRushingTheServer() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        waiting = { entered.complete(Unit); release.await(); true }
        val run = async { runTurn { n, _ -> if (n == 1) throw EtaHttpException(503) else text("ok") } }
        try {
            withTimeout(5000) {
                entered.await()
                assertTrue(control.pause())
                while (markers.size < 2) yield()
                assertEquals(listOf(2000L, null), markers)
                assertTrue(control.resume())
                yield()
                assertEquals(1, seen.size)
                release.complete(Unit)
                assertEquals("ok", run.await())
                assertEquals(listOf(2000L, null), markers)
            }
        } finally {
            run.cancelAndJoin()
        }
    }

    @Test fun cancellationClearsTheMarkerBeforeLeavingBackoff() = runBlocking {
        val started = CompletableDeferred<Unit>()
        waiting = { started.complete(Unit); awaitCancellation() }
        val run = async { runTurn { _, _ -> throw EtaHttpException(503) } }
        try {
            withTimeout(5_000) { started.await() }
            assertEquals(listOf(2_000L), markers)
        } finally {
            run.cancelAndJoin()
        }
        assertEquals(listOf(2_000L, null), markers)
    }

    @Test fun progressSurvivesLongOutageAndDroppedPartialStreamsWithoutRepeatingTools() = runBlocking {
        val done = runTurn { n, emit ->
            when (n) {
                1 -> operation()
                2 -> { emit("unfinished"); throw EOFException() }
                3 -> throw SocketException("reset")
                4 -> throw UnknownHostException()
                in 5..42 -> throw EtaHttpException(503)
                else -> text("done")
            }
        }
        assertEquals("done", done)
        assertEquals(41, waits.size)
        assertEquals(41, retries.size)
        assertEquals(waits.flatMap { listOf(true, false) }, parks)
        assertEquals(listOf(2000L, 4000L, 8000L, 16000L), waits.take(4))
        assertTrue(waits.drop(7).all { it in 30_000L..120_000L })
        assertEquals(listOf("once"), calls)
        assertTrue(seen.drop(1).all { it.toString().contains("receipt-unique") && !it.toString().contains("unfinished") })
        assertFalse(history.any { "unfinished" in it.text })
        assertEquals("done", history.last().text)
    }

    @Test fun boundedCodexRetryKeepsPriorResultsAndDiscardsAnUnconfirmedCommand() = runBlocking {
        enabled = false
        val unfinished = JSONObject().put("type", "response.output_item.done").put("output_index", 0)
            .put("item", JSONObject().put("type", "function_call").put("call_id", "task-2")
                .put("name", "arch_run").put("arguments", """{"command":"unconfirmed"}"""))
        val answer = runTurn { n, emit ->
            when (n) {
                1 -> operation()
                2 -> readEtaCodexResponse("data: $unfinished\n\n".byteInputStream(), onText = emit)
                else -> text("done")
            }
        }
        assertEquals("done", answer)
        assertEquals(listOf("once"), calls)
        assertEquals(listOf(EtaDiagnosticsIssue.StreamInterrupted), retries)
        assertEquals(3, seen.size)
        assertEquals(seen[1].toString(), seen[2].toString())
        assertTrue(seen[2].toString().contains("receipt-unique"))
        assertFalse(seen[2].toString().contains("unconfirmed"))
        assertTrue(markers.isEmpty())
    }

    @Test fun rateLimitWithAnExplicitLongWaitIsRespected() = runBlocking {
        val limit = etaHttpFailure(429, object : HttpURLConnection(URI("https://example.invalid").toURL()) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getHeaderField(name: String?) = if (name == "Retry-After") "185" else null
            override fun getErrorStream() = """{"error":{"code":"rate_limit_exceeded"}}""".byteInputStream()
        })
        assertEquals("ok", runTurn { n, _ -> if (n == 1) throw limit else text("ok") })
        assertEquals(listOf(185000L), waits)
    }

    @Test fun unavailableProviderHonoursRetryAfterWithoutRepeatingCompletedTools() = runBlocking {
        val limit = etaHttpFailure(503, object : HttpURLConnection(URI("https://example.invalid").toURL()) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getHeaderField(name: String?) = if (name == "Retry-After") "185" else null
        })
        assertEquals("ok", runTurn { n, _ ->
            when (n) {
                1 -> operation()
                2 -> throw limit
                else -> text("ok")
            }
        })
        assertEquals(listOf(185000L), waits)
        assertEquals(listOf("once"), calls)
        assertEquals(listOf(true, false), parks)
    }

    private fun assertPropagated(expected: Throwable, actual: Throwable?) {
        assertEquals(expected.javaClass, actual?.javaClass)
        assertEquals(expected.message, actual?.message)
        assertTrue(generateSequence(actual) { it.cause }.any { it === expected })
    }

    @Test fun switchingOffStopsAWaitWithoutSendingAnExtraRequest() = runBlocking {
        waiting = { enabled = false; false }
        val failed = SocketException()
        val error = runCatching { runTurn { _, emit -> emit("partial"); throw failed } }.exceptionOrNull()
        assertPropagated(failed, error)
        assertEquals(listOf(2_000L), waits)
        assertEquals(1, seen.size)
        assertEquals(EtaControlPhase.Finished, control.phase)
    }

    @Test fun cancellationDuringBackoffIsPromptAndDoesNotExecuteTheNextCommand() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        waiting = { entered.complete(Unit); awaitCancellation() }
        val run = async {
            runCatching { runTurn { n, emit ->
                when (n) {
                    1 -> { emit("partial"); throw EOFException() }
                    else -> operation()
                }
            } }
        }
        try {
            withTimeout(7000) { entered.await() }
        } finally {
            run.cancelAndJoin()
        }
        assertTrue(calls.isEmpty())
        assertEquals(1, seen.size)
        assertEquals(EtaControlPhase.Finished, control.phase)
    }

    @Test fun pausingWhileOfflineKeepsTheSameSlotReleasedUntilResume() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        waiting = { entered.complete(Unit); release.await(); true }
        val run = async { runCatching { runTurn { n, emit ->
            if (n == 1) { emit("incomplete"); throw EOFException() }
            text("ok")
        } } }
        try {
            withTimeout(7000) {
                entered.await()
                assertTrue(control.pause())
                release.complete(Unit)
                yield()
                assertEquals(listOf(true), parks)
                assertEquals(1, seen.size)
                assertTrue(control.resume())
                assertEquals("ok", run.await().getOrThrow())
                assertEquals(listOf(true, false), parks)
            }
        } finally {
            run.cancelAndJoin()
        }
    }

    @Test fun accountAndProtocolFailuresNeverRetry() = runBlocking {
        val failures = listOf(EtaHttpException(401), EtaHttpException(403), EtaHttpException(429), EtaHttpException(400),
            EtaResponseFailure(EtaDiagnosticsIssue.ProviderRejected, "rejected"), IllegalArgumentException("malformed"))
        for (error in failures) {
            var requests = 0
            val result = runCatching {
                val api = EtaApiControl(continuity = continuity)
                val provider = EtaProvider { _, _, _, _ -> requests += 1; throw error }
                EtaAgent(tools, "test", provider).run(config, emptyList(), "go", "", control = api, onTranscript = {}) {}
            }.exceptionOrNull()
            assertPropagated(error, result)
            assertEquals(1, requests)
        }
        assertTrue(waits.isEmpty())
    }

    @Test fun outputCapsContinueFromSavedPartialTextWithoutInventingUserTurns() = runBlocking {
        val partials = listOf("paragraph 1", "paragraph 2", "paragraph 3")
        val endings = listOf("length", "max_tokens", "max_output_tokens")
        val result = runTurn { n, _ ->
            when (n) {
                1 -> operation()
                in 2..4 -> text(partials[n - 2], endings[n - 2])
                else -> text("finished")
            }
        }
        assertEquals("finished", result)
        assertEquals(listOf("once"), calls)
        assertTrue(history.none { it.role == "user" })
        assertEquals(partials + "finished", history.filter { it.role == "assistant" && it.text.isNotBlank() }.map { it.text })
        seen.drop(2).forEachIndexed { index, input ->
            assertTrue(input.toString().contains(partials[index]))
            assertTrue(input.toString().contains("receipt-unique"))
            assertTrue(input.getJSONObject(input.length() - 1).getString("content").contains("continue", true))
        }
    }

    @Test fun repeatedCutoffsStopWithoutDuplicatingTextOrTools() = runBlocking {
        val error = runCatching {
            runTurn { n, _ ->
                check(n <= 3)
                text("same section", "length")
            }
        }.exceptionOrNull()
        assertEquals(EtaDiagnosticsIssue.OutputLimit, (error as EtaResponseFailure).issue)
        assertEquals(2, seen.size)
        assertEquals(1, history.count { it.text == "same section" })
    }

    @Test fun disablingTheModePreservesNormalBehaviourForOutputLimits() = runBlocking {
        enabled = false
        val error = runCatching { runTurn { _, _ -> text("tiny", "length") } }.exceptionOrNull()
        assertEquals(EtaDiagnosticsIssue.OutputLimit, (error as EtaResponseFailure).issue)
        assertEquals(1, seen.size)
    }

    @Test fun codexCliCanRetryNetworkBeforeDispatchButNeverRepeatsAnAcceptedTurn() = runBlocking {
        var attempts = 0
        val answer = etaRunWithCodexRecovery(EtaLocalChat(saved), false, etaContextWindow(emptyList()), "home", { it },
            { _, _ -> }, continuity = continuity) { thread, _, emit ->
            assertEquals(saved, thread)
            if (++attempts < 6) {
                emit(EtaLocalCodexEvent.Failed("resume_failed", EtaDiagnosticsIssue.Network))
                throw EtaLocalCodexFailure("resume_failed", EtaDiagnosticsIssue.Network)
            }
            "done"
        }
        assertEquals("done", answer)
        assertEquals(6, attempts)
        assertTrue(waits.isNotEmpty())
        attempts = 0
        val error = runCatching {
            etaRunWithCodexRecovery(EtaLocalChat(saved), false, etaContextWindow(emptyList()), "home", { it },
                { _, _ -> }, continuity = continuity) { _, _, emit ->
                attempts++
                emit(EtaLocalCodexEvent.Ready(saved))
                throw EtaLocalCodexFailure("resume_failed", EtaDiagnosticsIssue.Network)
            }
        }.exceptionOrNull()
        assertTrue(error is EtaLocalCodexFailure)
        assertEquals(1, attempts)
    }
}
