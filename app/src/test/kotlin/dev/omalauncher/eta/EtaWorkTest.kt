package dev.omalauncher.eta

import dev.omalauncher.linux.ScreenApp
import dev.omalauncher.linux.ScreenCommandsTest.FakeScreen
import dev.omalauncher.linux.ScreenNode
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaWorkTest {
    private val app = ScreenApp("example.editor", "Notes")
    private val phone = FakeScreen(app)
    private val session = EtaAndroidScreen()
    private var trusted = true
    private var grants = 0

    private fun args() = JSONObject().put("package", app.pkg)
    private suspend fun call(name: String, data: JSONObject) =
        session.execute(name, data, phone, "dev.omalauncher.oml", false, { true }, { trusted }) { target, _ ->
            assertEquals(app, target)
            grants++
            true
        }

    private suspend fun read(since: String? = null): JSONObject {
        val result = call(ANDROID_READ, args().putOpt("since", since))
        assertFalse(result.text, result.isError)
        return JSONObject(result.text)
    }

    private fun action(frame: String, op: String, value: String) = args().put("frame", frame)
        .put("action", op).put("args", JSONArray(listOf(value)))

    @Test fun deltaRequiresAnotherAuthorizedReadAndDoesNotRecycleAnAction() = runBlocking {
        phone.extra = List(25) { ScreenNode("Text", "row-$it", "", "", listOf(10, it, 42, it + 1)) }
        val original = read()
        val frame = original.getString("frame")
        phone.extra = phone.extra.dropLast(2) + phone.extra[23].copy(text = "update")
        val diff = read(frame)
        assertEquals(2, grants)
        assertEquals(frame, diff.getString("since"))
        assertEquals(1, diff.getJSONArray("nodes").length())
        assertEquals("update", diff.getJSONArray("nodes").getJSONObject(0).getString("text"))
        assertEquals(26, diff.getJSONArray("removed").getInt(0))
        assertTrue(diff.toString().length * 3 < original.toString().length)
        assertTrue(call(ANDROID_ACTION, action(frame, "tap", "0")).isError)
        assertTrue(phone.done.isEmpty())
        val fresh = read("absent")
        assertFalse(fresh.has("since"))
        assertEquals(26, fresh.getJSONArray("nodes").length())
        assertNotEquals(frame, fresh.getString("frame"))
    }

    @Test fun verifyOnlyObservableChangeWithoutLeakingNewScreenText() = runBlocking {
        phone.pages = listOf("before", "private next page")
        val first = read().getString("frame")
        val scroll = call(ANDROID_ACTION, action(first, "scroll", "down"))
        assertFalse(scroll.isError)
        assertEquals("changed", JSONObject(scroll.text).getString("observation"))
        assertFalse(scroll.text.contains("private next page"))
        val second = read().getString("frame")
        val tap = call(ANDROID_ACTION, action(second, "tap", "0"))
        assertEquals("unchanged", JSONObject(tap.text).getString("observation"))
        assertFalse(tap.text.contains("verified"))
        trusted = false
        val last = call(ANDROID_ACTION, action(read().getString("frame"), "tap", "0"))
        assertFalse(JSONObject(last.text).has("observation"))
    }

    @Test fun keepProviderMeteringWithoutAddingItToFutureMessages() = runBlocking {
        val body = """{"choices":[{"message":{"content":"yes"},"finish_reason":"stop"}],"usage":{"total_tokens":26,"test":"hidden"}}"""
        val message = readEtaChatResponse(body.byteInputStream(), "application/json") {}
        assertEquals(26L, message.optLong("_eta_tokens", -1))
        assertFalse(message.toString().contains("hidden"))
        val restored = dev.omalauncher.eta.vendor.AgentConversationCodec.assistantHistoryMessage(message, emptyList())
        assertFalse(restored.has("_eta_tokens"))
    }

    @Test fun streamReportsOnlyActualTokenCounts() = runBlocking {
        val delta = """{"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}],"usage":{"prompt_tokens":12,"completion_tokens":9}}"""
        val stream = "data: $delta\n\ndata: [DONE]\n\n"
        assertEquals(21L, readEtaTurn(stream.byteInputStream()) {}.optLong("_eta_tokens", -1))
        val bad = stream.replace(":9}", ":-1}")
        assertFalse(readEtaTurn(bad.byteInputStream()) {}.has("_eta_tokens"))
    }

    @Test fun aggregateCodexTokensAndIgnorePrivateOutput() = runBlocking {
        val text = """{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":42,"output_tokens":5},"output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"done"}]}]}}"""
        val message = readEtaCodexResponse("data: $text\n\n".byteInputStream()) {}
        assertEquals(47L, message.optLong("_eta_tokens", -1))
        assertFalse(message.getJSONArray("_eta_codex_output").toString().contains("input_tokens"))
    }

    @Test fun steerMustKeepTheOriginalTaskTogetherWithTheCorrectionDuringCompaction() {
        val original = JSONObject().put("role", "user").put("content", "Edit only tmp.txt")
        val update = JSONObject().put("role", "user").put("content", "Use Russian")
        val messages = JSONArray().put(original)
            .put(JSONObject().put("role", "assistant").put("content", "abc".repeat(90_000)))
            .put(update)
        val window = dev.omalauncher.eta.vendor.etaProviderWindow(messages, dev.omalauncher.eta.vendor.EtaResultPages(), original)
        assertTrue(window.toString().contains("Edit only tmp.txt"))
        assertTrue(window.toString().contains("Use Russian"))
        assertTrue(window.toString().length < 1000)
    }

    @Test fun aSeparateUsageEventCannotChangeTheAnswerOrAddTools() = runBlocking {
        val events = listOf(
            """{"choices":[{"delta":{"content":"done"},"finish_reason":"stop"}]}""",
            """{"choices":[],"usage":{"total_tokens":49}}""",
            """{"choices":[{"delta":{"content":"late"},"finish_reason":"stop"}]}""",
            "[DONE]"
        ).joinToString("") { "data: $it\n\n" }
        val result = readEtaChatResponse(events.byteInputStream(), "text/event-stream", expectUsage = true) {}
        assertEquals("done", result.getString("content"))
        assertEquals(49L, result.getLong(ETA_TOKENS))
        assertFalse(readEtaTurn(events.byteInputStream()) {}.has(ETA_TOKENS))
    }

    @Test fun invalidatingAScreenForAManualHandoffDoesNotRenewPermissions() = runBlocking {
        val first = read().getString("frame")
        session.invalidate()
        assertTrue(call(ANDROID_ACTION, action(first, "tap", "0")).isError)
        assertTrue(phone.done.isEmpty())
        assertFalse(read(first).has("since"))
        val denied = session.execute(ANDROID_READ, args(), phone, "dev.omalauncher.oml", false, { true }) { _, _ -> false }
        assertTrue(denied.isError)
        session.invalidate()
        assertTrue(call(ANDROID_READ, args()).isError)
    }

    @Test fun missingUsageCannotHangAnOtherwiseCompleteReply() = runBlocking {
        val finish = """data: {"choices":[{"delta":{"content":"done"},"finish_reason":"stop"}]}""" + "\n\n"
        val stream = object : java.io.ByteArrayInputStream(finish.toByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (available() == 0) fail("Attempted an unbounded read after finish_reason")
                return super.read(b, off, len)
            }
        }
        val result = readEtaTurn(stream, expectUsage = true) {}
        assertEquals("done", result.getString("content"))
        assertFalse(result.has(ETA_TOKENS))
    }

    @Test fun malformedOptionalUsageDoesNotDiscardOrRetryAToolBatch() = runBlocking {
        val finish = """data: {"choices":[{"delta":{"tool_calls":[{"id":"test","function":{"name":"launcher_state","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}"""
        val stream = (finish + "\n\ndata: {not-usage}\n\n").byteInputStream()
        val result = readEtaTurn(stream, expectUsage = true) {}
        assertEquals("test", result.getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        assertFalse(result.has(ETA_TOKENS))
    }
}
