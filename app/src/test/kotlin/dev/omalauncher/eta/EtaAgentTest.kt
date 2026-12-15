package dev.omalauncher.eta

import com.sun.net.httpserver.HttpServer
import dev.omalauncher.widgets.BuildLimits
import dev.omalauncher.widgets.WidgetEngine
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
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAgentTest {
    private val config = EtaConfig("unit-test-secret", "test/model")
    private val limits = BuildLimits(readsTexts = true, readsCallLog = true)
    private val systemPrompt = etaApiSystemPrompt(limits)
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
        workshopEffort: EtaReasoningEffort? = null,
        describe: ((EtaAttachment.Image) -> String)? = null,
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
            test(EtaAgent(tools, systemPrompt, openRouterReasoning = workshopEffort, describeLocalImage = describe) { url.openConnection() as HttpURLConnection }, requests)
            assertTrue(headers.all { it == "Bearer ${config.apiKey}" })
        } finally {
            server.stop(0)
        }
    }

    @Test fun onlyExplicitOpenRouterWorkshopEffortChangesTheWirePayload() = runBlocking {
        val answer = chunk(JSONObject().put("content", "Done"), "stop") + stop
        mock(listOf(answer, answer), workshopEffort = EtaReasoningEffort.HIGH) { agent, requests ->
            agent.run(config, emptyList(), "Calendar", events::add)
            agent.run(config.copy(provider = EtaProviderId.OPENAI), emptyList(), "Calendar", events::add)
            assertEquals("high", requests[0].getJSONObject("reasoning").getString("effort"))
            assertFalse(requests[1].has("reasoning"))
        }
        mock(listOf(answer)) { agent, requests ->
            agent.run(config, emptyList(), "Ordinary chat", events::add)
            assertFalse(requests.single().has("reasoning"))
        }
    }

    @Test fun usesTheInstalledGuideAndItsFlavorLimits() {
        val play = BuildLimits(readsTexts = false, readsCallLog = false)
        val playPrompt = etaApiSystemPrompt(play)

        assertTrue(playPrompt.endsWith(WidgetEngine.agentGuide(play)))
        assertTrue(playPrompt.contains(BuildLimits.NO_TEXTS))
        assertFalse(systemPrompt.contains(BuildLimits.NO_TEXTS))
        assertFalse(playPrompt.contains("kwgt_begin"))
        assertTrue(ETA_CLI_BRIDGE.contains(WidgetEngine.GUEST_GUIDE))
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
            assertEquals("system", firstMessages.getJSONObject(0).getString("role"))
            assertEquals(systemPrompt, firstMessages.getJSONObject(0).getString("content"))
            assertTrue(systemPrompt.endsWith(WidgetEngine.agentGuide(limits)))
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
            assertEquals(listOf(
                EtaEvent.Progress(1, EtaPhase.Requesting), EtaEvent.Progress(1, EtaPhase.Tools, 1),
                EtaEvent.ToolStarted("inspect_home"), EtaEvent.ToolFinished("inspect_home", EtaToolResult("widget 42")),
                EtaEvent.Progress(2, EtaPhase.Requesting), EtaEvent.Progress(2, EtaPhase.FirstText),
                EtaEvent.Text("Widget "), EtaEvent.Text("42"), EtaEvent.Progress(2, EtaPhase.Finished),
            ), events)
        }
    }

    @Test fun imageAndTextSurviveTheToolRoundWithoutPersistingInputContents() = runBlocking {
        val image = EtaAttachment.Image("screen.jpg", byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0x11, 0x22, 0xff.toByte(), 0xd9.toByte()))
        val file = EtaAttachment.Text("layout.txt", "private attachment body")
        val final = chunk(JSONObject().put("content", "Checked"), "stop")
        for (provider in listOf(EtaProviderId.OPENROUTER, EtaProviderId.OPENAI)) {
            mock(listOf(callRound, final)) { agent, requests ->
                var transcript = emptyList<EtaMessage>()
                val answer = agent.run(config.copy(provider = provider), emptyList(), "Inspect", "Home", listOf(image, file),
                    { transcript = it }, events::add)
                assertEquals("Checked", answer)
                assertEquals(2, requests.size)
                val sent = requests.map { request ->
                    val messages = request.getJSONArray("messages")
                    (0 until messages.length()).map(messages::getJSONObject).single { it.getString("role") == "user" }.getJSONArray("content")
                }
                assertEquals(sent[0].toString(), sent[1].toString())
                val parts = (0 until sent[0].length()).map(sent[0]::getJSONObject)
                val picture = parts.single { it.getString("type") == "image_url" }.getJSONObject("image_url").getString("url")
                assertTrue(picture.startsWith("data:image/jpeg;base64,"))
                assertArrayEquals(image.jpeg, java.util.Base64.getDecoder().decode(picture.substringAfter(',')))
                assertTrue(parts.any { it.optString("text").contains(file.content) })
                val stored = transcript.map { it.text + it.providerMessage.orEmpty() }
                assertFalse(stored.any { picture in it || file.content in it || file.name in it })
                assertEquals(listOf("assistant", "tool", "assistant"), transcript.map { it.role })
            }
        }
        assertEquals(2, seen.size)
    }

    @Test fun deepSeekInLauncherChatReceivesOnlyLocalImageDetails() = runBlocking {
        val image = EtaAttachment.Image("screen.jpg", byteArrayOf(-1,-40,1,-1,-39))
        mock(listOf(chunk(JSONObject().put("content", "ok"), "stop")), describe = { "local-palette" }) { api, requests ->
            api.run(config.copy(provider = EtaProviderId.DEEPSEEK), emptyList(), "match", "", listOf(image), {}, events::add)
            val sent = requests.single().getJSONArray("messages")
            val body = sent.getJSONObject(sent.length() - 1).getString("content")
            assertTrue(body.startsWith("match\n\nAttached text file"))
            assertTrue(body.contains("local-palette"))
            assertFalse(sent.toString().contains("data:image/"))
            assertFalse(body.contains("screen.jpg"))
        }
    }

    @Test fun directDeepSeekRejectsImagesBeforeOpeningConnectionAndAcceptsTextOnly() = runBlocking {
        val direct = config.copy(provider = EtaProviderId.DEEPSEEK)
        val image = EtaAttachment.Image("a.jpg", byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte()))
        mock(emptyList()) { agent, requests ->
            val failure = runCatching { agent.run(direct, emptyList(), "", "", listOf(image), {}, events::add) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException && "DeepSeek" in failure.message.orEmpty())
            assertTrue(requests.isEmpty())
        }
        mock(listOf(chunk(JSONObject().put("content", "Read"), "stop"))) { agent, requests ->
            agent.run(direct, emptyList(), "", "", listOf(EtaAttachment.Text("note.txt", "Файл")), {}, events::add)
            val messages = requests.single().getJSONArray("messages")
            val user = messages.getJSONObject(messages.length() - 1)
            assertTrue(user.get("content") is String)
            assertTrue(user.getString("content").contains("Файл"))
        }
        assertTrue(seen.isEmpty())
    }

    @Test fun etaReturnsStructuredTruncationToTheModelWithoutExecutingTheCall() = runBlocking {
        val partial = chunk(call("truncated", "inspect_home", "{"), "length")
        val final = chunk(JSONObject().put("content", "No change"), "stop")
        mock(listOf(partial, final)) { agent, requests ->
            assertEquals("No change", agent.run(config, emptyList(), "Inspect home", events::add))
            val messages = requests.last().getJSONArray("messages")
            val reply = messages.getJSONObject(messages.length() - 1)
            assertEquals("truncated", reply.getString("tool_call_id"))
            assertEquals("TRUNCATED_TOOL_CALL", JSONObject(reply.getString("content")).getString("code"))
            assertTrue(seen.isEmpty())
        }
    }

    @Test fun structuredRunHistoryRecoversAStoppedBatchWithoutReplayingTheTool() = runBlocking {
        var checkpoint = emptyList<EtaMessage>()
        val user = EtaMessage("user", "Inspect home")
        mock(listOf(callRound)) { agent, _ ->
            val failure = runCatching {
                agent.run(config, emptyList(), user.text, "Home context", { rows ->
                    checkpoint = rows
                    throw kotlinx.coroutines.CancellationException("Test stopped after assistant checkpoint")
                }, events::add)
            }.exceptionOrNull()
            assertTrue(failure is kotlinx.coroutines.CancellationException)
            assertTrue(seen.isEmpty())
            assertEquals("assistant", checkpoint.single().role)
        }
        val final = chunk(JSONObject().put("content", "It was interrupted"), "stop")
        mock(listOf(final)) { agent, requests ->
            val answer = agent.run(config, listOf(user) + checkpoint, "What happened?", events::add)
            assertEquals("It was interrupted", answer)
            val messages = requests.single().getJSONArray("messages")
            val result = messages.getJSONObject(messages.length() - 2)
            assertEquals("tool", result.getString("role"))
            assertEquals("call-42", result.getString("tool_call_id"))
            assertEquals("TOOL_INTERRUPTED", JSONObject(result.getString("content")).getString("code"))
            assertTrue(seen.isEmpty())
        }
    }

    @Test fun checkpointIncludesAssistantAndConsecutiveToolResultsAndKeepsProviderMetadata() = runBlocking {
        var checkpoint = emptyList<EtaMessage>()
        val thinking = JSONObject().put("reasoning_content", "thinking")
        val final = chunk(JSONObject().put("content", "Finished"), "stop")
        mock(listOf(chunk(thinking) + callRound, final)) { agent, requests ->
            agent.run(config, emptyList(), "Inspect", "Current tile 42", { checkpoint = it }, events::add)
            assertTrue(requests.first().getJSONArray("messages").toString().contains("Current tile 42"))
            assertEquals(listOf("assistant", "tool", "assistant"), checkpoint.map { it.role })
            assertEquals("call-42", JSONObject(checkpoint[1].providerMessage!!).getString("tool_call_id"))
            assertTrue(checkpoint.first().providerMessage!!.contains("thinking"))
        }
        mock(listOf(final)) { agent, requests ->
            agent.run(config, listOf(EtaMessage("user", "Inspect")) + checkpoint, "Again?", events::add)
            val messages = requests.first().getJSONArray("messages")
            assertEquals("call-42", messages.getJSONObject(messages.length() - 3).getString("tool_call_id"))
            assertEquals(1, seen.size)
        }
    }

    private val codexSession = EtaConfig("", "test/codex", EtaProviderId.CODEX, EtaCodexSession("account", "subject", "test-token", "test-refresh", Long.MAX_VALUE))

    @Test fun codexReconnectsToOnlyTheUnfinishedRequestAndKeepsCompletedActions() = runBlocking {
        val requests = mutableListOf<String>()
        val codex = EtaProvider { _, input, _, emit ->
            requests.add(input.toString())
            when (requests.size) {
                1 -> call("first", "inspect_home", "{}").put("finish_reason", "tool_calls")
                2 -> readEtaCodexResponse("""data: {"type":"response.output_item.done","item":{"type":"function_call","call_id":"lost","name":"inspect_home","arguments":"{}"},"output_index":1}""".byteInputStream(), onText = emit)
                3 -> JSONObject().put("content", "Done").put("finish_reason", "stop")
                else -> error("Unexpected retry")
            }
        }
        assertEquals("Done", EtaAgent(tools, systemPrompt, codex).run(codexSession, emptyList(), "Inspect", events::add))
        assertEquals(1, seen.size)
        assertEquals(3, requests.size)
        assertEquals(requests[1], requests[2])
        assertEquals(listOf(EtaDiagnosticsIssue.StreamInterrupted), events.filterIsInstance<EtaEvent.Progress>().mapNotNull { it.retry })
    }

    @Test fun switchingProviderOnlyTransfersVisibleConversation() = runBlocking {
        var transcript = emptyList<EtaMessage>()
        val fakeCodex = EtaProvider { _, messages, _, _ ->
            if (messages.getJSONObject(messages.length() - 1).getString("role") == "user") {
                call("private-call", "inspect_home", "{}").put("finish_reason", "tool_calls")
                    .put("_eta_codex_output", JSONArray().put("signed-private-output"))
            } else JSONObject().put("content", "It is on page 2").put("finish_reason", "stop")
        }
        EtaAgent(tools, systemPrompt, codex = fakeCodex).run(codexSession, emptyList(), "Locate", "", { transcript = it }, events::add)
        assertTrue(transcript.all { it.providerOrigin == EtaProviderId.CODEX })
        assertTrue(transcript.first().providerMessage!!.contains("signed-private-output"))
        val final = chunk(JSONObject().put("content", "All right"), "stop")
        mock(listOf(final)) { agent, requests ->
            agent.run(config, listOf(EtaMessage("user", "Locate")) + transcript, "Thanks", events::add)
            val payload = requests.single().getJSONArray("messages").toString()
            assertTrue(payload.contains("It is on page 2"))
            assertFalse(payload.contains("signed-private-output"))
            assertFalse(payload.contains("private-call"))
            assertFalse(payload.contains("widget 42"))
        }
    }

    @Test fun customEndpointsOnlyReceiveTheirOwnToolHistory() = runBlocking {
        val a = config.copy(provider = EtaProviderId.CUSTOM, baseUrl = "https://example.test/a")
        val b = a.copy(baseUrl = "https://example.test/b")
        val history = listOf(
            EtaMessage("user", "Inspect"),
            EtaMessage("assistant", "", call("host-a", "inspect_home", "{}").put("role", "assistant").toString(),
                a.provider, providerProfileKey = a.profileKey),
            EtaMessage("tool", "endpoint-specific", """{"role":"tool","tool_call_id":"host-a"}""",
                a.provider, providerProfileKey = a.profileKey),
            EtaMessage("assistant", "Visible result", providerOrigin = a.provider, providerProfileKey = a.profileKey),
        )
        val answer = chunk(JSONObject().put("content", "Done"), "stop") + stop
        mock(listOf(answer, answer)) { agent, requests ->
            agent.run(a, history, "Same service", events::add)
            agent.run(b, history, "Different service", events::add)
            assertTrue(requests.first().toString().contains("endpoint-specific"))
            assertTrue(requests.last().toString().contains("Visible result"))
            assertFalse(requests.last().toString().contains("endpoint-specific"))
            assertFalse(requests.last().toString().contains("host-a"))
        }
    }

    @Test fun aTransientProviderRetryReusesThePreviousToolReplyAndDoesNotRerunIt() = runBlocking {
        var tries = 0
        val requests = mutableListOf<String>()
        val provider = EtaProvider { _, messages, _, _ ->
            requests += messages.toString()
            when (++tries) {
                1 -> call("retry-call", "inspect_home", "{}").put("finish_reason", "tool_calls")
                2 -> throw EtaHttpException(503)
                else -> JSONObject().put("content", "Done").put("finish_reason", "stop")
            }
        }
        val answer = EtaAgent(tools, systemPrompt, codex = provider).run(codexSession, emptyList(), "Inspect", events::add)
        assertEquals("Done", answer)
        assertEquals(1, seen.size)
        assertEquals(3, tries)
        assertEquals(requests[1], requests[2])
    }

    @Test fun directDeepSeekReplaysItsReasoningOnTheToolTurn() = runBlocking {
        val thinking = chunk(JSONObject().put("reasoning_content", "provider thought signature"))
        val end = chunk(JSONObject().put("content", "Checked"), "stop")
        mock(listOf(thinking + callRound, end)) { agent, requests ->
            val direct = config.copy(provider = EtaProviderId.DEEPSEEK, model = "deepseek-chat")
            agent.run(direct, emptyList(), "Inspect", events::add)
            assertEquals("deepseek-chat", requests.last().getString("model"))
            val messages = requests.last().getJSONArray("messages")
            val assistant = messages.getJSONObject(messages.length() - 2)
            assertEquals("provider thought signature", assistant.getString("reasoning_content"))
            assertFalse(assistant.has("reasoning"))
            assertFalse(assistant.has("finish_reason"))
        }
    }

    @Test fun providerHistoryFilterAvoidsParsingSavedToolArgumentsAndPreservesCanonicalInput() {
        val calls = call("old", "inspect_home", JSONObject().put("large", "a".repeat(90000)).toString()).getJSONArray("tool_calls")
        val clean = JSONObject().put("role", "assistant").put("tool_calls", calls)
        assertSame(clean, etaChatHistoryMessage(clean, EtaProviderId.OPENAI))
        val private = JSONObject(clean.toString()).put(ETA_CODEX_OUTPUT, JSONArray().put("opaque"))
            .put("reasoning", "provider thought").put("reasoning_details", JSONArray().put("private"))
        val direct = etaChatHistoryMessage(private, EtaProviderId.DEEPSEEK)
        assertFalse(direct.has(ETA_CODEX_OUTPUT))
        assertFalse(direct.has("reasoning_details"))
        assertEquals("provider thought", direct.getString("reasoning_content"))
        assertSame(private.getJSONArray("tool_calls"), direct.getJSONArray("tool_calls"))
        assertTrue(private.has(ETA_CODEX_OUTPUT))
        assertFalse(private.has("reasoning_content"))
    }

    @Test fun explicitlyPublicSummaryHasItsOwnBoundedEventAndNoRetryAfterVisibleOutput() = runBlocking {
        var attempts = 0
        val provider = object : EtaProvider {
            override suspend fun complete(config: EtaConfig, messages: JSONArray, tools: JSONArray, onText: suspend (String) -> Unit): JSONObject =
                error("summary route expected")
            override suspend fun completeWithSummary(config: EtaConfig, messages: JSONArray, tools: JSONArray,
                onText: suspend (String) -> Unit, onSummary: suspend (String) -> Unit): JSONObject {
                attempts++
                onSummary("x".repeat(9000))
                throw EtaHttpException(503)
            }
        }
        val error = runCatching { EtaAgent(tools, systemPrompt, codex = provider).run(codexSession, emptyList(), "Inspect", events::add) }.exceptionOrNull()
        assertTrue(error is EtaHttpException)
        assertEquals(1, attempts)
        assertEquals(listOf(EtaEvent.Progress(1, EtaPhase.Requesting), EtaEvent.Summary("x".repeat(4096))), events)
        assertTrue(seen.isEmpty())
    }

    @Test fun ordinaryChatEndpointsNeverSendCodexEffortFromAnUnrelatedProfile() = runBlocking {
        val final = chunk(JSONObject().put("content", "Done"), "stop")
        for (provider in listOf(EtaProviderId.DEEPSEEK, EtaProviderId.OPENAI, EtaProviderId.OPENROUTER)) {
            mock(listOf(final)) { agent, requests ->
                val leakedSelection = config.copy(provider = provider, reasoningEffort = EtaReasoningEffort.HIGH,
                    codexReasoning = EtaReasoningOptions(config.model, listOf(EtaReasoningEffort.HIGH)))
                agent.run(leakedSelection, emptyList(), "Hello", events::add)
                assertFalse(requests.single().has("reasoning"))
                assertFalse(requests.single().has("reasoning_effort"))
            }
        }
    }

    @Test fun privateReasoningDoesNotStartResponseTextOrProduceASummary() = runBlocking {
        val private = chunk(JSONObject().put("reasoning_content", "HIDDEN_THOUGHT"))
        val text = chunk(JSONObject().put("content", "Ответ"), "stop")
        mock(listOf(private + text)) { agent, _ ->
            agent.run(config.copy(provider = EtaProviderId.DEEPSEEK), emptyList(), "Здравствуйте", events::add)
            assertEquals(listOf(EtaEvent.Progress(1, EtaPhase.Requesting), EtaEvent.Progress(1, EtaPhase.FirstText),
                EtaEvent.Text("Ответ"), EtaEvent.Progress(1, EtaPhase.Finished)), events)
        }
    }

    @Test fun leadingWhitespaceIsPreservedButDoesNotCountAsFirstText() = runBlocking {
        val text = chunk(JSONObject().put("content", " \n")) + chunk(JSONObject().put("content", "Answer"), "stop")
        mock(listOf(text)) { agent, _ ->
            assertEquals(" \nAnswer", agent.run(config, emptyList(), "Hello", events::add))
            assertEquals(listOf(EtaEvent.Progress(1, EtaPhase.Requesting), EtaEvent.Text(" \n"),
                EtaEvent.Progress(1, EtaPhase.FirstText), EtaEvent.Text("Answer"), EtaEvent.Progress(1, EtaPhase.Finished)), events)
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

    @Test fun longFragmentedDeepSeekToolCallSurvivesLargeSseOverhead() = runBlocking {
        val fragment = chunk(call(null, "", "word")).replace("{\"choices", "{\"model\":\"" + "x".repeat(220) + "\",\"choices")
        val response = chunk(call("widget", "inspect_home", "{\"source\":\"")) +
            fragment.repeat(3500) + chunk(call(null, "", "\"}"), "tool_calls") + stop
        assertTrue(response.length > 1_048_576)
        mock(listOf(response, chunk(JSONObject().put("content", "Done"), "stop"))) { agent, _ ->
            val deepSeek = config.copy(provider = EtaProviderId.DEEPSEEK)
            assertEquals("Done", agent.run(deepSeek, emptyList(), "Inspect", events::add))
            assertEquals("word".repeat(3500), seen.single().getString("source"))
        }
    }

    @Test fun interruptedStreamRetriesOnlyThePendingRequestAfterSixCompletedActions() = runBlocking {
        val rounds = (1..6).map { callRound.replace("call-42", "call-$it") }
        val truncated = chunk(call("next", "inspect_home", "{"))
        mock(rounds + truncated + chunk(JSONObject().put("content", "Done"), "stop")) { agent, requests ->
            assertEquals("Done", agent.run(config.copy(provider = EtaProviderId.DEEPSEEK), emptyList(), "Inspect", events::add))
            assertEquals(6, seen.size)
            assertEquals(8, requests.size)
            assertEquals(requests[6].toString(), requests[7].toString())
            assertEquals(listOf(EtaDiagnosticsIssue.StreamInterrupted), events.filterIsInstance<EtaEvent.Progress>().mapNotNull { it.retry })
        }
    }

    @Test fun midEventDisconnectRetriesBeforeTextAndNeverExecutesTheBrokenCall() = runBlocking {
        val partial = """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"argum"""
        val answer = chunk(JSONObject().put("content", "Done"), "stop")
        mock(listOf(partial, answer)) { agent, requests ->
            assertEquals("Done", agent.run(config, emptyList(), "Inspect", events::add))
            assertEquals(2, requests.size)
            assertEquals(requests[0].toString(), requests[1].toString())
        }
        val started = chunk(JSONObject().put("content", "Beginning")) + partial
        mock(listOf(started, answer)) { agent, requests ->
            val error = runCatching { agent.run(config, emptyList(), "Inspect", events::add) }.exceptionOrNull()
            assertTrue(error is java.io.EOFException)
            assertEquals(1, requests.size)
        }
        assertTrue(seen.isEmpty())
    }

    @Test fun compatibleHostKeepsContextAfterTwentyThreeCallsAndADrop() = runBlocking {
        val rounds = (1..23).map {
            chunk(call("step-$it", "inspect_home", JSONObject().put("page", it).toString()), "tool_calls")
        }
        val interrupted = chunk(JSONObject().put("reasoning_content", "thinking"))
        mock(rounds + interrupted + chunk(JSONObject().put("content", "Done"), "stop")) { agent, requests ->
            val custom = config.copy(provider = EtaProviderId.CUSTOM, baseUrl = "https://example.invalid/v1")
            assertEquals("Done", agent.run(custom, emptyList(), "Inspect", events::add))
            assertEquals((1..23).toList(), seen.map { it.getInt("page") })
            assertEquals(25, requests.size)
            assertEquals(requests[23].toString(), requests[24].toString())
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
        val error = runCatching { EtaAgent(tools, systemPrompt) { connection }.run(config, emptyList(), "Hello", events::add) }.exceptionOrNull()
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
        val run = launch(Dispatchers.Default) { EtaAgent(tools, systemPrompt) { connection }.run(config, emptyList(), "Hello", events::add) }
        withTimeout(3_000) {
            reading.await()
            run.cancelAndJoin()
            assertEquals(0L, disconnected.count)
        }
        assertTrue(seen.isEmpty())
    }

    @Test fun cancelledRequestsIgnoreLateHeadersBeforeOpeningAnotherStream() = runBlocking {
        val waiting = CompletableDeferred<Unit>()
        val opening = CountDownLatch(1)
        val disconnected = CountDownLatch(1)
        val connection = object : HttpURLConnection(URL("https://example.invalid")) {
            override fun connect() = Unit
            override fun getOutputStream() = java.io.ByteArrayOutputStream()
            override fun getResponseCode(): Int {
                waiting.complete(Unit)
                disconnected.await(4, TimeUnit.SECONDS)
                return 200
            }
            override fun getInputStream(): java.io.InputStream {
                opening.countDown()
                return callRound.byteInputStream()
            }
            override fun disconnect() = disconnected.countDown()
            override fun usingProxy() = false
        }
        val job = launch(Dispatchers.Default) { EtaAgent(tools, systemPrompt) { connection }.run(config, emptyList(), "test", events::add) }
        withTimeout(4000) { waiting.await(); job.cancelAndJoin() }
        assertTrue(seen.isEmpty())
        assertEquals(1L, opening.count)
        assertEquals(0L, disconnected.count)
    }

    @Test fun stoppingAModelStalledMidStreamDoesNotWaitForAnotherByte() = runBlocking {
        val received = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            exchange.requestBody.use { require(it.readBytes().isNotEmpty()) }
            exchange.responseHeaders.set("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { output ->
                output.write(chunk(JSONObject().put("content", "Partial")).toByteArray())
                output.flush()
                release.await(8, TimeUnit.SECONDS)
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:" + server.address.port + "/v1"
            val local = EtaConfig("", "test", EtaProviderId.CUSTOM, baseUrl = base)
            val job = launch(Dispatchers.Default) {
                EtaAgent(tools, systemPrompt).run(local, emptyList(), "test") {
                    if (it is EtaEvent.Text && it.delta == "Partial") received.complete(Unit)
                }
            }
            withTimeout(4000) { received.await() }
            val stopped = withTimeoutOrNull(2000) { job.cancelAndJoin(); true }
            assertEquals(true, stopped)
            assertTrue(job.isCancelled)
            assertTrue(seen.isEmpty())
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
