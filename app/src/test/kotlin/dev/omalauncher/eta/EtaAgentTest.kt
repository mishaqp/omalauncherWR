package dev.omalauncher.eta

import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAgentTest {
    private val config = EtaConfig("unit-test-secret", "test/model")
    private val events = mutableListOf<EtaEvent>()
    private val seen = mutableListOf<JSONObject>()
    private val spec = EtaToolSpec("inspect_home", "Inspect home", JSONObject("""{"type":"object"}"""))
    private val tools = object : EtaTools {
        override val specs = listOf(spec)
        override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
            assertEquals(spec.name, name)
            seen.add(arguments)
            return EtaToolResult("widget 42")
        }
    }

    private fun chunk(delta: JSONObject, reason: String? = null): String {
        val choice = JSONObject().put("index", 0).put("delta", delta).put("finish_reason", reason ?: JSONObject.NULL)
        return "data: " + JSONObject().put("choices", JSONArray().put(choice)) + "\n\n"
    }

    private fun call(id: String?, name: String, args: String, index: Int = 0): JSONObject {
        val fn = JSONObject().put("name", name).put("arguments", args)
        val item = JSONObject().put("index", index).put("type", "function").put("function", fn)
        if (id != null) item.put("id", id)
        return JSONObject().put("tool_calls", JSONArray().put(item))
    }

    private val stop = "data: [DONE]\n\n"
    private val callRound get() = chunk(call("call-42", "inspect_", "{\"page\":")) +
        chunk(call(null, "home", "2}"), "tool_calls") + stop

    private suspend fun mock(
        replies: List<String>,
        test: suspend (EtaAgent, List<JSONObject>) -> Unit,
    ) {
        val requests = mutableListOf<JSONObject>()
        val headers = mutableListOf<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/chat") { exchange ->
            val request = exchange.requestBody.bufferedReader().use { JSONObject(it.readText()) }
            requests.add(request)
            headers.add(exchange.requestHeaders.getFirst("Authorization"))
            val body = replies.getOrElse(requests.lastIndex) { "data: [DONE]\n\n" }.toByteArray()
            exchange.responseHeaders.set("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val url = URL("http://127.0.0.1:${server.address.port}/chat")
            test(EtaAgent(tools) { url.openConnection() as HttpURLConnection }, requests)
            assertTrue(headers.all { it == "Bearer ${config.apiKey}" })
        } finally {
            server.stop(0)
        }
    }

    @Test fun streamsARealTwoTurnRequestAndReturnsTheExactToolResultToTheProvider() = runBlocking {
        val answer = chunk(JSONObject().put("content", "Widget ")) + chunk(JSONObject().put("content", "42"), "stop") + stop
        mock(listOf(callRound, answer)) { agent, requests ->
            val history = listOf(EtaMessage("user", "Earlier"), EtaMessage("assistant", "Hello"))
            assertEquals("Widget 42", agent.run(config, history, "Look at page 2", events::add))
            assertEquals(2, requests.size)
            val first = requests.first()
            assertEquals("test/model", first.getString("model"))
            assertEquals("inspect_home", first.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name"))
            val firstMessages = first.getJSONArray("messages")
            assertEquals("Earlier", firstMessages.getJSONObject(1).getString("content"))
            val messages = requests.last().getJSONArray("messages")
            assertEquals(firstMessages.length() + 2, messages.length())
            val toolCall = messages.getJSONObject(messages.length() - 2).getJSONArray("tool_calls").getJSONObject(0)
            assertEquals("call-42", toolCall.getString("id"))
            assertEquals("inspect_home", toolCall.getJSONObject("function").getString("name"))
            val result = messages.getJSONObject(messages.length() - 1)
            assertEquals("tool", result.getString("role"))
            assertEquals("call-42", result.getString("tool_call_id"))
            assertTrue(result.getString("content").contains("widget 42"))
            assertFalse(requests.any { it.toString().contains(config.apiKey) })
            assertEquals(2, seen.single().getInt("page"))
            assertEquals(listOf(EtaEvent.ToolStarted("inspect_home"), EtaEvent.ToolFinished("inspect_home", EtaToolResult("widget 42")),
                EtaEvent.Text("Widget "), EtaEvent.Text("42")), events)
        }
    }

    @Test fun brokenOrTruncatedProviderTurnsNeverDispatchHalfACommand() = runBlocking {
        val call = call("x", "inspect_home", "{}")
        for (incomplete in listOf(chunk(call), chunk(call, "length") + stop, chunk(call, "error") + stop)) {
            mock(listOf(incomplete)) { agent, _ ->
                assertTrue(runCatching { agent.run(config, emptyList(), "Inspect home", events::add) }.isFailure)
            }
        }
        assertTrue(seen.isEmpty())
    }

    @Test fun interleavedCallsKeepTheirIndexesAndFailedArgumentsReachTheModelAsAnError() = runBlocking {
        val first = chunk(call("later", "inspect_", "", index = 1)) +
            chunk(call("earlier", "inspect_home", "[]", index = 0)) +
            chunk(call(null, "home", "{\"page\":3}", index = 1), "tool_calls")
        val final = chunk(JSONObject().put("content", "Checked"), "stop")
        mock(listOf(first, final)) { agent, requests ->
            assertEquals("Checked", agent.run(config, emptyList(), "Inspect", events::add))
            assertEquals(3, seen.single().getInt("page"))
            val messages = requests.last().getJSONArray("messages")
            val error = messages.getJSONObject(messages.length() - 2)
            val success = messages.getJSONObject(messages.length() - 1)
            assertEquals("earlier", error.getString("tool_call_id"))
            assertFalse(JSONObject(error.getString("content")).getBoolean("ok"))
            assertEquals("later", success.getString("tool_call_id"))
            assertTrue(JSONObject(success.getString("content")).getBoolean("ok"))
            assertEquals(listOf(true, false), events.filterIsInstance<EtaEvent.ToolFinished>().map { it.result.isError })
        }
    }

    @Test fun repeatedIdsNeverReplayACompletedAction() = runBlocking {
        mock(listOf(callRound, callRound)) { agent, requests ->
            val failure = runCatching { agent.run(config, emptyList(), "Inspect", events::add) }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("repeated a tool call ID"))
            assertEquals(2, requests.size)
            assertEquals(1, seen.size)
        }
    }

    @Test fun aToolAbsentFromTheRegisteredAdapterIsNeverExecuted() = runBlocking {
        val unknown = chunk(call("not-registered", "unlisted_action", "{}"), "tool_calls")
        val final = chunk(JSONObject().put("content", "Tool unavailable"), "stop")
        mock(listOf(unknown, final)) { agent, requests ->
            assertEquals("Tool unavailable", agent.run(config, emptyList(), "Inspect", events::add))
            assertTrue(seen.isEmpty())
            val messages = requests.last().getJSONArray("messages")
            val result = JSONObject(messages.getJSONObject(messages.length() - 1).getString("content"))
            assertFalse(result.getBoolean("ok"))
            assertEquals("Unknown tool", result.getString("result"))
        }
    }

    @Test fun httpFailureExposesOnlyItsNumericStatus() = runBlocking {
        val connection = object : HttpURLConnection(URL("https://example.invalid")) {
            override fun connect() = Unit
            override fun getOutputStream() = java.io.ByteArrayOutputStream()
            override fun getResponseCode() = 401
            override fun disconnect() = Unit
            override fun usingProxy() = false
        }
        val error = runCatching { EtaAgent(tools) { connection }.run(config, emptyList(), "Hello", events::add) }.exceptionOrNull()
        assertTrue(error is EtaHttpException)
        assertEquals(401, (error as EtaHttpException).status)
        assertFalse(error.message.orEmpty().contains(config.apiKey))
    }

    @Test fun cancellationDisconnectsAWaitingConnection() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val disconnected = CountDownLatch(1)
        val connection = object : HttpURLConnection(URL("https://example.invalid")) {
            override fun connect() = Unit
            override fun getOutputStream() = java.io.ByteArrayOutputStream()
            override fun getResponseCode(): Int {
                reading.complete(Unit)
                disconnected.await(5, TimeUnit.SECONDS)
                return 503
            }
            override fun disconnect() = disconnected.countDown()
            override fun usingProxy() = false
        }
        val run = launch(Dispatchers.Default) { EtaAgent(tools) { connection }.run(config, emptyList(), "Hello", events::add) }
        withTimeout(3_000) {
            reading.await()
            run.cancelAndJoin()
            assertEquals(0L, disconnected.count)
        }
        assertTrue(seen.isEmpty())
    }
}
