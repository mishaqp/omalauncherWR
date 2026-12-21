package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaProviderStreamTest {
    @Test fun invalidChatEventsCannotReturnExecutableCalls() = runBlocking {
        val call = """{"index":0,"id":"a","type":"function","function":{"name":"arch_run","arguments":"{}"}}"""
        val delta = """"tool_calls":[$call]"""
        val choice = """"finish_reason":"tool_calls","delta":{$delta}"""
        val events = listOf(
            """{"choices":[{$choice,"error":{"message":"failed"}}]}""",
            """{"choices":[{"finish_reason":"tool_calls","delta":{$delta,"error":{"message":"failed"}}}]}""",
            """{"choices":[{"finish_reason":"tool_calls","delta":{$delta,"role":"user"}}]}""",
            """{"choices":[{$choice}]}{"error":"failed"}""",
        )
        val accepted = events.filter { runCatching { readEtaTurn("data: $it\n\n".byteInputStream()) {} }.isSuccess }
        assertTrue(accepted.toString(), accepted.isEmpty())
    }

    @Test fun invalidCodexEventsCannotReturnExecutableCalls() = runBlocking {
        val call = """{"type":"function_call","call_id":"a","name":"arch_run","arguments":"{}"}"""
        val response = """"status":"completed","output":[$call]"""
        val events = listOf(
            """{"type":"response.completed","response":{$response,"error":{"message":"failed"}}}""",
            """{"type":"response.completed","response":{$response}}{"error":"failed"}""",
        )
        val accepted = events.filter { runCatching { readEtaCodexResponse("data: $it\n\n".byteInputStream()) {} }.isSuccess }
        assertTrue(accepted.toString(), accepted.isEmpty())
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
        val owner = EtaConfig("", "codex", EtaProviderId.CODEX, EtaCodexSession("a", "s", "access", "refresh", 1))
        val next = EtaMessage("user", "Next")
        val unscoped = AgentConversationCodec.restore(listOf(row, next), owner.provider, owner.conversationKey)
        assertEquals(listOf("Hello", "Next"), unscoped.map { it.getString("content") })
        assertFalse(unscoped.toString().contains("signed"))
        val owned = row.copy(providerProfileKey = owner.conversationKey)
        val restored = AgentConversationCodec.restore(listOf(owned, next), owner.provider, owner.conversationKey)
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
