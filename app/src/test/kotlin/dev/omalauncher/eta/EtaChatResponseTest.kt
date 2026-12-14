package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaChatResponseTest {
    private fun response(message: JSONObject, reason: String = "stop") =
        JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message).put("finish_reason", reason))).toString()

    private fun tool(arguments: String = "{}") = JSONObject().put("id", "call1").put("type", "function")
        .put("function", JSONObject().put("name", "inspect_home").put("arguments", arguments))

    @Test fun nonStreamingProvidersEmitOnlyTheAssistantTextOnce() = runBlocking {
        val shown = mutableListOf<String>()
        val body = response(JSONObject().put("role", "assistant").put("content", "Привет").put("reasoning_content", "private"))
        val result = readEtaChatResponse(("\uFEFF" + body).byteInputStream(), "Application/JSON; charset=UTF-8") { shown += it }
        assertEquals(listOf("Привет"), shown)
        assertEquals("stop", result.getString("finish_reason"))
        assertFalse(result.toString().contains("private"))
    }

    @Test fun refusalsAndTruncationSurviveNormalization() = runBlocking {
        val refused = response(JSONObject().put("content", JSONObject.NULL).put("refusal", "No"))
        val shown = mutableListOf<String>()
        val message = readEtaChatResponse(refused.byteInputStream(), "application/json") { shown += it }
        assertTrue(message.getBoolean("refusal"))
        assertEquals(listOf("No"), shown)
        val partial = response(JSONObject().put("content", "partial"), "length")
        val truncated = readEtaChatResponse(partial.byteInputStream(), "application/json") { shown += it }
        assertEquals("length", truncated.getString("finish_reason"))
        assertEquals(listOf("No", "partial"), shown)
    }

    @Test fun preservesToolSignaturesAndNeverUpgradesAnIncompleteBatch() = runBlocking {
        val call = tool().put("extra_content", JSONObject().put("signature", "abc"))
        val source = JSONObject().put("tool_calls", JSONArray().put(call)).put("reasoning_content", "private")
        for (reason in listOf("tool_calls", "length")) {
            val result = readEtaChatResponse(response(source, reason).byteInputStream(), "application/json") { fail() }
            assertEquals(reason, result.getString("finish_reason"))
            assertEquals("private", result.getString("reasoning_content"))
            val parsed = AgentConversationCodec.parseToolCalls(result).single()
            assertEquals("call1", parsed.id)
            assertEquals("abc", parsed.raw.getJSONObject("extra_content").getString("signature"))
        }
    }

    @Test fun malformedOversizedFilteredOrIncompleteMessagesDoNotPublishContentOrErrorDetails() = runBlocking {
        val invalid = JSONObject().put("content", "private")
        val repeated = JSONArray().put(tool()).put(tool())
        val bodies = listOf(
            """{"error":{"message":"private"}}""", """{"private":""", response(invalid) + "trailing",
            response(invalid, "content_filter"), response(invalid, "error"), response(invalid, "tool_calls"),
            response(invalid.put("role", "user")), response(JSONObject().put("content", "x".repeat(65_537))),
            response(JSONObject().put("tool_calls", repeated), "tool_calls"),
            response(JSONObject().put("tool_calls", JSONArray().put(tool(""))), "tool_calls"),
            response(JSONObject().put("tool_calls", JSONArray().put(tool("x".repeat(96 * 1024 + 1)))), "tool_calls"),
            response(JSONObject().put("tool_calls", JSONArray().put(tool())).put("refusal", "No"), "tool_calls"),
            response(JSONObject().put("content", "private").put("extra", "x".repeat(1_048_576))),
        )
        for (body in bodies) {
            val shown = mutableListOf<String>()
            val error = runCatching { readEtaChatResponse(body.byteInputStream(), "application/json") { shown += it } }.exceptionOrNull()
            assertNotNull(error)
            assertFalse(error?.message.orEmpty().contains("private"))
            assertTrue(shown.isEmpty())
        }
    }

    @Test fun customHostsCanReturnJsonOrSseWithAnIncorrectMediaType() = runBlocking {
        val body = "  " + response(JSONObject().put("content", "done"))
        for (type in listOf(null, "text/plain", "text/event-stream")) {
            val text = mutableListOf<String>()
            val result = readEtaChatResponse(body.byteInputStream(), type) { text += it }
            assertEquals("done", result.getString("content"))
            assertEquals(listOf("done"), text)
        }
        val stream = """data: {"choices":[{"delta":{"content":"yes"},"finish_reason":"stop"}]}"""
        assertEquals("yes", readEtaChatResponse(stream.byteInputStream(), "application/json") {}.getString("content"))
        val failure = runCatching { readEtaChatResponse("<html>private".byteInputStream(), "text/html") {} }.exceptionOrNull()
        assertEquals(EtaDiagnosticsIssue.Protocol, (failure as EtaResponseFailure).issue)
        assertFalse(failure.message.orEmpty().contains("private"))
    }

    @Test fun keepsTheStreamPathWhenTheMediaTypeIsMissingOrSse() = runBlocking {
        val stream = """data: {"choices":[{"delta":{"content":"yes"},"finish_reason":"stop"}]}"""
        for (contentType in listOf(null, "text/event-stream; charset=utf-8")) {
            val result = readEtaChatResponse(stream.byteInputStream(), contentType) { assertEquals("yes", it) }
            assertEquals("yes", result.getString("content"))
        }
    }
}
