package dev.omalauncher.eta

import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaContinuationProtocolTest {
    private val delta = """data: {"type":"response.output_text.delta","output_index":1,"content_index":0,"delta":"partial"}"""
    private val exhausted = """data: {"type":"response.incomplete","response":{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"usage":{"total_tokens":310}}}"""

    @Test fun codexIncompleteTextCarriesItsFinishReasonButNeverAnIncompleteTool() = runBlocking {
        val chunks = mutableListOf<String>()
        val assistant = readEtaCodexResponse("$delta\n\n$exhausted\n\n".byteInputStream()) { chunks.add(it) }
        assertEquals(listOf("partial"), chunks)
        assertEquals("partial", assistant.getString("content"))
        assertEquals("max_output_tokens", assistant.getString("finish_reason"))
        assertEquals(310, assistant.getInt(ETA_TOKENS))
        assertFalse(assistant.has(ETA_CODEX_OUTPUT))
        assertFalse(assistant.has("tool_calls"))
    }

    @Test fun codexDisconnectAndProviderRejectionAreDistinguishable() = runBlocking {
        val error = runCatching { readEtaCodexResponse("$delta\n\n".byteInputStream()) {} }.exceptionOrNull()
        assertEquals(EtaDiagnosticsIssue.StreamInterrupted, (error as? EtaResponseFailure)?.issue)
        for (stream in listOf(
                "$delta\n\n" + exhausted.replace("max_output_tokens", "content_filter"),
                "$delta\n\n" + exhausted.replace("incomplete", "failed"),
                "$delta\n\ndata: {\"type\":\"response.function_call_arguments.delta\",\"output_index\":1,\"delta\":\"{}\"}\n\n$exhausted",
                "$delta\n\ndata: {\"type\":\"response.output_item.done\",\"output_index\":2,\"item\":{\"type\":\"function_call\"}}\n\n$exhausted",
                "$delta\n\ndata: {\"type\":\"response.refusal.delta\",\"delta\":\"refused\"}\n\n$exhausted",
                "$delta\n\n" + exhausted.replace("\"usage\":", "\"output\":[{\"type\":\"function_call\"}],\"usage\":"),
                exhausted,
            )) {
            val rejected = runCatching { readEtaCodexResponse("$stream\n\n".byteInputStream()) {} }.exceptionOrNull()
            assertNotNull(rejected)
            assertNotEquals(EtaDiagnosticsIssue.StreamInterrupted, (rejected as? EtaResponseFailure)?.issue)
        }
    }

    @Test fun disableInterruptsOfflineWaitAndReleasesTheNetworkObserver() = runBlocking {
        val enabled = MutableStateFlow(true)
        val waiting = CompletableDeferred<Unit>()
        var released = false
        val attempt = async { awaitEtaRetry(0, enabled) {
            waiting.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                released = true
            }
        } }
        withTimeout(7000) {
            waiting.await()
            enabled.value = false
            assertFalse(attempt.await())
            assertTrue(released)
            assertFalse(awaitEtaRetry(0, enabled) { fail() })
            enabled.value = true
            assertTrue(awaitEtaRetry(0, enabled) {})
        }
    }

    @Test fun interruptedHttpSequenceContinuesWithoutDuplicatingAnyToolOrPartialDraft() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<JSONObject>()
        val effects = mutableListOf<String>()
        val delays = mutableListOf<Long>()
        val tools = object : EtaTools {
            override val specs = listOf(EtaToolSpec("arch_run", "test", JSONObject()))
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                effects.add(name)
                return EtaToolResult("existing-effect-123")
            }
        }
        server.createContext("/chat") { exchange ->
            val request = exchange.requestBody.bufferedReader().use { JSONObject(it.readText()) }
            requests.add(request)
            if (requests.size in 2..6 || requests.size > 9) {
                exchange.sendResponseHeaders(if (requests.size <= 6) 503 else 400, -1)
                exchange.close()
            } else {
                exchange.responseHeaders.set("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                val response = when (requests.size) {
                    1 -> """{"choices":[{"delta":{"tool_calls":[{"id":"task1","function":{"name":"arch_run","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}"""
                    7 -> """{"choices":[{"delta":{"content":"discarded!"}}]}"""
                    8 -> """{"choices":[{"delta":{"content":"first part","tool_calls":[]},"finish_reason":"length"}]}"""
                    else -> """{"choices":[{"delta":{"content":"second part"},"finish_reason":"stop"}]}"""
                }
                exchange.responseBody.use { stream ->
                    stream.write("data: $response\n\n".toByteArray())
                    if (requests.size != 7) stream.write("data: [DONE]\n\n".toByteArray())
                }
            }
        }
        server.start()
        try {
            val url = URI("http://127.0.0.1:${server.address.port}/chat").toURL()
            val agent = EtaAgent(tools, "test") { url.openConnection() as HttpURLConnection }
            val control = EtaApiControl(continuity = EtaContinuity({ true }) { delays.add(it); true })
            var checkpoint = emptyList<EtaMessage>()
            val final = withTimeout(30_000) {
                agent.run(EtaConfig("local-fixture", "test", EtaProviderId.OPENAI), emptyList(), "Do it", "",
                    control = control, onTranscript = { checkpoint = it }) {}
            }
            assertEquals("second part", final)
            assertEquals(9, requests.size)
            assertEquals(listOf("arch_run"), effects)
            assertEquals(6, delays.size)
            assertTrue(requests.drop(1).all { it.toString().contains("existing-effect-123") })
            assertTrue(requests.last().toString().contains("first part"))
            assertTrue(requests.none { it.toString().contains("discarded!") })
            assertTrue(checkpoint.none { it.text.contains("discarded!") })
        } finally {
            server.stop(0)
        }
    }
}
