package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.AgentModelRetry
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaProviderStreamTest {
    @Test fun anUnterminatedFrameStopsAtTheEventLimitWithoutReadingTheRestOfTheResponse() = runBlocking {
        val stream = ByteArrayInputStream(("data: " + "x".repeat(4 * ETA_SSE_EVENT_BYTES)).toByteArray())
        val before = stream.available()
        val failure = runCatching { readProviderSse(stream) { _, _ -> error("Incomplete frame") } }.exceptionOrNull()
        assertEquals(EtaDiagnosticsIssue.OutputLimit, (failure as? EtaResponseFailure)?.issue)
        assertTrue(before - stream.available() <= ETA_SSE_EVENT_BYTES + 16 * 1024)
    }

    @Test fun theLineBudgetRestartsOnCrOrLfAndDoesNotCountTheInitialByteOrderMark() = runBlocking {
        val payload = "я".repeat((ETA_SSE_EVENT_BYTES - 6) / 2)
        val frame = "data: $payload"
        val input = "\uFEFF$frame\r\r$frame\n\n$frame\r\n\r\n"
        var calls = 0
        readProviderSse(input.byteInputStream()) { data, _ ->
            assertEquals(payload.length, data.length)
            assertTrue(payload == data)
            calls++
            true
        }
        assertEquals(3, calls)
    }

    @Test fun smallCodexDeltasDoNotExhaustTheAnswerBudgetWithFraming() = runBlocking {
        val delta = """data: {"type":"response.output_text.delta","item_id":"msg_abc","output_index":1,"content_index":0,"delta":"ы"}"""
        val stream = (delta + "\n\n").repeat(10_000) + """data: {"type":"response.completed","response":{"status":"completed"}}"""
        assertTrue(stream.length > 1_048_576)
        val visible = StringBuilder()
        val answer = readEtaCodexResponse(stream.byteInputStream()) { visible.append(it) }
        assertEquals("ы".repeat(10_000), visible.toString())
        assertEquals(visible.toString(), answer.getString("content"))
    }

    @Test fun cutCodexFramesRetryOnlyBeforeAnyOutputIsVisible() = runBlocking {
        val complete = """data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"OK"}]}]}}"""
        val cut = """data: {"type":"response.output_item.done","item":{"type":"function_call","argum"""
        val call = """data: {"type":"response.output_item.done","item":{"type":"function_call","call_id":"c1","name":"read","arguments":"{}"},"output_index":0}"""
        val text = """data: {"type":"response.output_text.delta","delta":"Hi"}"""
        val summary = """data: {"type":"response.reasoning_summary_text.delta","delta":"Hi","output_index":0,"summary_index":0}"""
        for (prefix in listOf("", call, text, summary)) {
            for (ending in listOf("", cut)) {
                var requests = 0
                val visible = StringBuilder()
                var showedSummary = false
                val result = runCatching {
                    AgentModelRetry {}.complete(request = { emit ->
                        val data = if (++requests == 1) prefix + "\n\n" + ending else complete
                        readEtaCodexResponse(data.byteInputStream(), { showedSummary = true }, emit)
                    }, onText = { visible.append(it) }, hasVisibleSummary = { showedSummary })
                }
                if (prefix == text || prefix == summary) {
                    assertEquals(1, requests)
                    assertEquals(EtaDiagnosticsIssue.StreamInterrupted,
                        EtaDiagnosticsIssue.fromProviderFailure(result.exceptionOrNull() as Exception))
                    assertEquals(if (prefix == text) "Hi" else "", visible.toString())
                } else {
                    assertEquals(2, requests)
                    assertTrue(result.getOrThrow().isNull("tool_calls"))
                    assertEquals("OK", visible.toString())
                }
            }
        }
    }

    @Test fun explicitCodexErrorsAndInvalidOrOversizedFramesAreNeverRetried() = runBlocking {
        val failed = """data: {"type":"response.failed"}"""
        val incomplete = """data: {"type":"response.done","response":{"status":"incomplete"}}"""
        val refusal = """data: {"type":"response.refusal.delta","delta":"declined"}"""
        val itemRefusal = """data: {"type":"response.output_item.done","output_index":1,"item":{"type":"message","content":[{"type":"refusal","refusal":"No"}]}}"""
        val item = "x".repeat(540_000)
        val retained = (0..1).joinToString("\n\n") {
            """data: {"type":"response.output_item.done","output_index":$it,"item":{"type":"reasoning","encrypted_content":"$item"}}"""
        }
        val oversized = """data: {"type":"response.completed","extra":"""" + "x".repeat(1_048_576) + "\"}"
        for (stream in listOf(failed, incomplete, refusal, itemRefusal, "data: [DONE]", "data: {invalid\n\n", retained, oversized)) {
            var requests = 0
            val failure = runCatching {
                AgentModelRetry {}.complete(request = { emit ->
                    requests++
                    readEtaCodexResponse(stream.byteInputStream(), onText = emit)
                }, onText = {})
            }.exceptionOrNull() as Exception
            assertEquals(1, requests)
            if (stream == retained || stream == oversized) {
                assertEquals(EtaDiagnosticsIssue.OutputLimit, EtaDiagnosticsIssue.fromProviderFailure(failure))
            }
        }
    }

    @Test fun brokenStreamsAndSizeLimitsProduceSpecificDiagnostics() = runBlocking {
        suspend fun issue(stream: String): EtaDiagnosticsIssue {
            val error = runCatching { readEtaTurn(stream.byteInputStream()) {} }.exceptionOrNull() as Exception
            return EtaDiagnosticsIssue.fromProviderFailure(error)
        }
        assertEquals(EtaDiagnosticsIssue.StreamInterrupted, issue("data: {}"))
        assertEquals(EtaDiagnosticsIssue.EmptyReply, issue("data: [DONE]"))
        assertEquals(EtaDiagnosticsIssue.ProviderRejected, issue("""data: {"choices":[{"finish_reason":"content_filter"}]}"""))
        assertEquals(EtaDiagnosticsIssue.Protocol, issue("data: badjson"))
        val cut = """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"argum"""
        assertEquals(EtaDiagnosticsIssue.StreamInterrupted, issue(cut))
        assertEquals(EtaDiagnosticsIssue.Protocol, issue("$cut\n\n"))
        val refusal = """data: {"choices":[{"delta":{"refusal":"No"}}]}"""
        assertEquals(EtaDiagnosticsIssue.ProviderRejected, issue("$refusal\n\n$cut"))
        assertEquals(EtaDiagnosticsIssue.OutputLimit, issue("data: " + "x".repeat(1_048_576)))
        val delta = """data: {"choices":[{"delta":{"reasoning_content":"${"x".repeat(20000)}"}}]}"""
        assertEquals(EtaDiagnosticsIssue.OutputLimit, issue((delta + "\n\n").repeat(53)))
    }

    @Test fun aChatRefusalWithNoContentIsShownOnceAndKeptInHistory() = runBlocking {
        val stream = """
            data: {"choices":[{"delta":{"content":null,"refusal":"Sorry, "}}]}

            data: {"choices":[{"delta":{"refusal":"I can't."},"finish_reason":"stop"}]}
        """.trimIndent()
        val shown = StringBuilder()
        val answer = readEtaTurn(stream.byteInputStream()) { shown.append(it) }
        assertTrue(answer.getBoolean("refusal"))
        assertEquals("Sorry, I can't.", shown.toString())
        val saved = AgentConversationCodec.assistantHistoryMessage(answer, emptyList())
        assertEquals(shown.toString(), saved.getString("content"))
    }

    @Test fun aChatRefusalDoesNotDuplicateTextOrTurnAnInterruptedStreamIntoASuccess() = runBlocking {
        val delta = """data: {"choices":[{"delta":{"refusal":"Sorry"}}]}"""
        val stop = """data: {"choices":[{"delta":{"content":"Sorry"},"finish_reason":"stop"}]}"""
        assertTrue(runCatching { readEtaTurn(delta.byteInputStream()) {} }.isFailure)
        val shown = StringBuilder()
        val answer = readEtaTurn("$delta\n\n$stop".byteInputStream()) { shown.append(it) }
        assertTrue(answer.getBoolean("refusal"))
        assertEquals("Sorry", shown.toString())
        assertEquals(shown.toString(), answer.getString("content"))
    }

    @Test fun aCodexItemSuppliesMissingAssistantTextWhenTheTerminalOnlyCarriesMetadata() = runBlocking {
        val stream = """
            data: {"type":"response.output_text.delta","output_index":1,"content_index":0,"delta":"Hel"}

            data: {"type":"response.output_item.done","output_index":1,"item":{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Hello!"}]}}

            data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"reasoning","id":"rs_1","encrypted_content":"signed"}]}}
        """.trimIndent()
        val shown = StringBuilder()
        val answer = readEtaCodexResponse(stream.byteInputStream()) { shown.append(it) }
        assertEquals("Hello!", shown.toString())
        assertEquals("Hello!", answer.getString("content"))
        val input = etaCodexRequest("codex", JSONArray().put(answer), JSONArray()).getJSONArray("input")
        assertEquals(2, input.length())
        assertEquals("signed", input.getJSONObject(0).getString("encrypted_content"))
        assertEquals("assistant", input.getJSONObject(1).getString("role"))
        assertTrue(input.getJSONObject(1).toString().contains("Hello!"))
    }

    @Test fun aCodexItemCannotReplaceAFullerStreamOrAddAnUnconfirmedCall() = runBlocking {
        val stream = """
            data: {"type":"response.output_text.done","output_index":1,"content_index":0,"text":"Hello!"}

            data: {"type":"response.output_item.done","output_index":1,"item":{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Hel"}]}}

            data: {"type":"response.output_item.done","output_index":2,"item":{"type":"function_call","call_id":"c1","name":"list_apps","arguments":"{}"}}

            data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"reasoning","id":"rs_1","encrypted_content":"signed"}]}}
        """.trimIndent()
        val shown = StringBuilder()
        val answer = readEtaCodexResponse(stream.byteInputStream()) { shown.append(it) }
        assertEquals("Hello!", shown.toString())
        assertEquals("Hello!", answer.getString("content"))
        assertEquals("stop", answer.getString("finish_reason"))
        assertTrue(answer.isNull("tool_calls"))
    }

    @Test fun leadingUtf8MarkerDoesNotDropTheFirstTokenOrBreakMultilineEvents() = runBlocking {
        val stream = "\uFEFFdata: {\"choices\":[{\"delta\":{\"content\":\"При\"}}]}\r\n\r\n" +
            "data: {\"choices\":[\ndata: {\"delta\":{\"content\":\"вет\"},\"finish_reason\":\"stop\"}]}\n\n"
        val text = mutableListOf<String>()
        val message = readEtaTurn(stream.byteInputStream()) { text += it }
        assertEquals(listOf("При", "вет"), text)
        assertEquals("Привет", message.getString("content"))
    }

    @Test fun privateReasoningKeepsTheRequestActiveWithoutLeakingIntoText() = runBlocking {
        for (field in listOf(""""reasoning_content":"private"""", """"reasoning":"private"""", """"reasoning_details":[{"text":"private"}]""")) {
            val stream = "data: {\"choices\":[{\"delta\":{$field}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"Reply\"},\"finish_reason\":\"stop\"}]}\n\n"
            val progress = EtaProviderProgress(170)
            withContext(progress) {
                delay(10)
                val start = System.nanoTime()
                val message = readEtaTurn(stream.byteInputStream()) { assertEquals("Reply", it) }
                val idleMs = progress.idleMillis()
                assertTrue(idleMs <= TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start))
                assertEquals("Reply", message.getString("content"))
            }
        }
    }

    @Test fun codexFinalPartsSupplyOnlyMissingTextWithAnEmptyTerminalOutput() = runBlocking {
        val stream = """
            data: {"type":"response.output_text.delta","output_index":1,"content_index":0,"delta":"Hel"}

            data: {"type":"response.output_text.done","output_index":1,"content_index":0,"text":"Hello"}

            data: {"type":"response.output_text.done","output_index":1,"content_index":1,"text":"!"}

            data: {"type":"response.output_text.done","output_index":1,"content_index":1,"text":"!"}

            data: {"type":"response.completed","response":{"status":"completed","output":[]}}
        """.trimIndent()
        val text = mutableListOf<String>()
        val message = readEtaCodexResponse(stream.byteInputStream()) { text += it }
        assertEquals(listOf("Hel", "lo", "!"), text)
        assertEquals("Hello!", message.getString("content"))
    }

    @Test fun streamedAssistantTextSurvivesReopeningWhenTerminalOutputContainsOnlyMetadata() = runBlocking {
        val stream = """
            data: {"type":"response.output_text.done","output_index":1,"content_index":0,"text":"Hello"}

            data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"reasoning","id":"rs_1","encrypted_content":"signed"}]}}
        """.trimIndent()
        val answer = readEtaCodexResponse(stream.byteInputStream()) {}
        val saved = AgentConversationCodec.assistantHistoryMessage(answer, emptyList())
        val row = AgentConversationCodec.transcriptMessage(saved, EtaProviderId.CODEX)
        val restored = AgentConversationCodec.restore(listOf(row, EtaMessage("user", "Next")), EtaProviderId.CODEX)
        val input = etaCodexRequest("codex", JSONArray(restored), JSONArray()).getJSONArray("input")
        assertEquals(3, input.length())
        assertEquals("signed", input.getJSONObject(0).getString("encrypted_content"))
        assertEquals("assistant", input.getJSONObject(1).getString("role"))
        assertEquals("Hello", input.getJSONObject(1).getString("content"))
        assertEquals("Next", input.getJSONObject(2).getString("content"))
    }

    @Test fun recoveringStreamedTextKeepsTheCallAndItsResultTogether() = runBlocking {
        val stream = """
            data: {"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":"Looking"}

            data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"function_call","call_id":"c1","name":"list_apps","arguments":"{}"}]}}
        """.trimIndent()
        val answer = readEtaCodexResponse(stream.byteInputStream()) {}
        val messages = JSONArray().put(answer).put(AgentConversationCodec.toolResultMessage("c1", "Done"))
        val input = etaCodexRequest("codex", messages, JSONArray()).getJSONArray("input")
        assertEquals(3, input.length())
        assertEquals("Looking", input.getJSONObject(0).getString("content"))
        assertEquals("function_call", input.getJSONObject(1).getString("type"))
        assertEquals("function_call_output", input.getJSONObject(2).getString("type"))
    }

    @Test fun codexDoneRefusalIsVisibleOnceAndStillRequiresTerminalCompletion() = runBlocking {
        val part = """data: {"type":"response.refusal.done","output_index":0,"content_index":0,"refusal":"No"}"""
        val terminal = """data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"No"}]}]}}"""
        assertTrue(runCatching { readEtaCodexResponse(part.byteInputStream()) {} }.isFailure)
        val text = mutableListOf<String>()
        val message = readEtaCodexResponse("$part\n\n$terminal".byteInputStream()) { text += it }
        assertEquals(listOf("No"), text)
        assertTrue(message.getBoolean("refusal"))
    }
}
