package dev.omalauncher.eta

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaWorkshopWireTest {
    private val screenshot = EtaAttachment.Image("preview.jpg", byteArrayOf(-1, -40, 42, -1, -39))
    private val prompt = "Make an OWL draft"

    private fun sample(kind: EtaWorkshopKind) = etaWorkshopSample(kind) { File("src/main/assets", it).inputStream() }.trim()

    private fun checkMessages(messages: JSONArray, kind: EtaWorkshopKind, image: Boolean) {
        assertEquals(2, messages.length())
        assertEquals(etaWorkshopInstructions(kind), messages.getJSONObject(0).getString("content"))
        val user = messages.getJSONObject(1)
        if (!image) {
            assertEquals(prompt, user.get("content"))
            return
        }
        val parts = user.getJSONArray("content")
        assertEquals(prompt, parts.getJSONObject(0).getString("text"))
        val picture = (0 until parts.length()).map(parts::getJSONObject).single { it.optString("type") == "image_url" }
        assertEquals("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(screenshot.jpeg),
            picture.getJSONObject("image_url").getString("url"))
    }

    private suspend fun draft(agent: EtaAgent, config: EtaConfig, kind: EtaWorkshopKind, image: Boolean) {
        val result = etaWorkshopReply(check = { etaCheckWorkshopSource(it, kind = kind) }) { _, _ ->
            agent.run(config, emptyList(), prompt, "", if (image) listOf(screenshot) else emptyList(), {}, {})
        }
        assertEquals(sample(kind), (result as EtaWorkshopReply.Build).checked.source)
    }

    @Test fun compatibleProvidersStreamCompilableDraftsWithoutToolsAndOnlyRouterReceivesEffort() = runBlocking {
        val cases = mapOf(EtaProviderId.OPENAI to EtaWorkshopKind.Program, EtaProviderId.CUSTOM to EtaWorkshopKind.Widget,
            EtaProviderId.OPENROUTER to EtaWorkshopKind.Game, EtaProviderId.DEEPSEEK to EtaWorkshopKind.Widget)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = LinkedBlockingQueue<JSONObject>()
        fun chunk(text: String, end: Boolean) = "data: " + JSONObject().put("choices", JSONArray().put(
            JSONObject().put("index", 0).put("delta", JSONObject().put("content", text))
                .put("finish_reason", if (end) "stop" else JSONObject.NULL))) + "\n\n"
        for ((provider, kind) in cases) {
            val stream = (chunk("Ready\n```owl\n", false) + chunk(sample(kind) + "\n```", true) + "data: [DONE]\n\n").toByteArray()
            server.createContext("/${provider.name}") { exchange ->
                requests.add(exchange.requestBody.bufferedReader().use { JSONObject(it.readText()) })
                exchange.responseHeaders.set("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, stream.size.toLong())
                exchange.responseBody.use { it.write(stream) }
            }
        }
        server.start()
        try {
            for ((provider, kind) in cases) {
                val url = URL("http://127.0.0.1:${server.address.port}/${provider.name}")
                val agent = EtaAgent(EtaWorkshopNoTools, etaWorkshopInstructions(kind), openRouterReasoning = EtaReasoningEffort.HIGH) {
                    url.openConnection() as HttpURLConnection
                }
                val config = EtaConfig("synthetic-key", "test/model", provider)
                val image = provider != EtaProviderId.DEEPSEEK
                if (!image) {
                    val error = runCatching { draft(agent, config, kind, true) }.exceptionOrNull()
                    assertTrue(error is IllegalArgumentException && "DeepSeek" in error.message.orEmpty())
                    assertTrue(requests.isEmpty())
                }
                draft(agent, config, kind, image)
                val request = requests.remove()
                assertTrue(requests.isEmpty())
                assertFalse(request.has("tools") || request.has("tool_choice"))
                if (provider == EtaProviderId.OPENROUTER) assertEquals("high", request.getJSONObject("reasoning").getString("effort"))
                else assertFalse(request.has("reasoning"))
                checkMessages(request.getJSONArray("messages"), kind, image)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test fun codexReceivesTheWorkshopBriefAndImageWithoutToolDefinitions() = runBlocking {
        val kind = EtaWorkshopKind.Widget
        val provider = EtaProvider { _, messages, tools, onText ->
            assertEquals(0, tools.length())
            checkMessages(messages, kind, true)
            val text = "```owl\n${sample(kind)}\n```"
            onText(text)
            JSONObject().put("content", text).put("finish_reason", "stop")
        }
        val session = EtaCodexSession("test", "subject", "synthetic-token", "synthetic-refresh", Long.MAX_VALUE)
        draft(EtaAgent(EtaWorkshopNoTools, etaWorkshopInstructions(kind), codex = provider),
            EtaConfig("", "test/codex", EtaProviderId.CODEX, session), kind, true)
    }
}
