package dev.omalauncher.eta

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaPromptLimitTest {
    private val chat = "1737e80a-7285-49c7-aec9-485abc5adff1"
    private val request = "11111111-2222-4333-8444-555555555555"
    private val cyrillic = "Я".repeat(31_997) + "кон"
    private val emoji = "🌿".repeat(31_999) + "🚀"
    private val quote = EtaQuote(0, "a".repeat(64), "\"".repeat(800))

    @Test fun countsUnicodeCharactersAndNeverSplitsTheLastSurrogatePair() {
        for (text in listOf(cyrillic, emoji, "Я".repeat(31_999) + "🌿")) {
            assertTrue(text.etaPromptFits())
            assertTrue(etaContextBriefValid(text))
            assertFalse((text + "🚀").etaPromptFits())
            assertFalse(etaContextBriefValid(text + "я"))
            assertEquals(text, (text + "🚀").etaPromptPrefix())
            assertEquals(quote.promptWith(text), EtaMessage("user", text, quote = quote).savedRequestText())
        }
    }

    @Test fun maximumDraftAndQueuedTurnReopenWithTheirFilesAndRejectOverflowAtomically() {
        val files = mutableMapOf<String, ByteArray>()
        fun store() = EtaDraftStorage("history.bin", files,
            { name, limit -> files[name]?.also { require(it.size <= limit) } },
            { name, bytes -> files[name] = bytes }, { files.remove(it) }, { files.keys.toList() })
        val notes = listOf(EtaAttachment.Text("notes.md", "я".repeat(32 * 1024)))
        for (text in listOf(cyrillic, emoji, "\u0001".repeat(31_999) + "x")) {
            val draft = EtaDraft(text, notes, queued = EtaQueuedMessage(request, text, notes, quote), quote = quote)
            store().save(chat, draft)
            assertEquals(draft, store().load(chat))
            assertThrows(IllegalArgumentException::class.java) { store().save(chat, draft.copy(text = text + "x")) }
            assertThrows(IllegalArgumentException::class.java) {
                store().save(chat, draft.copy(queued = EtaQueuedMessage(request, text + "x", notes)))
            }
            assertEquals(draft, store().load(chat))
        }
    }

    @Test fun largeTurnFallbackKeepsTheWholeQuestionAndItsIdentityAfterReopening() {
        val files = mutableMapOf<String, String>()
        fun archive() = EtaConversationArchive("history.bin", { name, _ -> files[name] },
            { name, value -> files[name] = value }, { files.remove(it) })
        val user = EtaMessage("user", emoji, requestId = request, quote = quote)
        val rows = listOf(user) + List(105) { EtaMessage("tool", "raw") } + EtaMessage("assistant", "ok")
        val kept = retainEtaTranscript(rows)
        assertEquals(user, kept.first())
        archive().save(chat, null, kept)
        assertEquals(user, etaDisplayHistory(archive().history(chat).messages).first())
    }

    @Test fun qwenHandoffPreservesLongEmojiRequestsAndShowsAnOmissionOnlyWhenNecessary() {
        fun handoff(text: String) = etaCodexLimitDraft(listOf(EtaMessage("user", text)), emptyList(), { it }) { "Task" }
        val fitsWithLabels = "🌿".repeat(31_900)
        assertTrue(fitsWithLabels in handoff(fitsWithLabels))
        val excerpt = handoff(emoji)
        assertTrue(etaContextBriefValid(excerpt))
        assertTrue("\n…\n" in excerpt)
        assertTrue(excerpt.endsWith("🚀"))
    }

    @Test fun codexTurnAndLiveClarificationAcceptAFullPromptPlusAnEscapedQuote() {
        val wire = mutableListOf<JSONObject>()
        val link = EtaLocalCodexProtocol { wire += JSONObject(it) }
        fun reply(result: String) = link.read(JSONObject().put("id", wire.last().get("id"))
            .put("result", JSONObject(result)).toString())
        fun text() = wire.last().getJSONObject("params").getJSONArray("input").getJSONObject(0).getString("text")
        link.open(null, "/root", "")
        reply("{}")
        reply("""{"thread":{"id":"$chat"}}""")
        val prompt = quote.promptWith(emoji)
        val context = etaExtraTurnContext(emoji, null, null)
        link.configuredTurn(prompt, emptyList(), EtaConsoleSettings(), catalogue = null, launcherContext = context)
        assertEquals(prompt, text())
        val inputs = wire.last().getJSONObject("params").getJSONArray("input")
        assertTrue(inputs.getJSONObject(1).getString("text").endsWith(JSONObject.quote(context)))
        reply("""{"turn":{"id":"one"}}""")
        link.read("""{"method":"turn/started","params":{"threadId":"$chat","turn":{"id":"one","status":"inProgress"}}}""")
        assertTrue(link.steer(request, prompt))
        assertEquals(prompt, text())
    }

    @Test fun qwenKeepsTheEntireQuestionAfterTheContext() {
        val wire = mutableListOf<JSONObject>()
        val link = EtaQwenProtocol { wire += JSONObject(it) }
        fun reply(result: String) = link.read("""{"jsonrpc":"2.0","id":${wire.last().getInt("id")},"result":$result}""")
        val context = etaExtraTurnContext(cyrillic, null, null)
        link.open(null, "/root", context)
        reply("""{"protocolVersion":1,"agentCapabilities":{"promptCapabilities":{"image":true}}}""")
        reply("""{"sessionId":"$chat"}""")
        val jpeg = ByteArray(350 * 1024).apply {
            this[0] = -1
            this[1] = -40
            this[lastIndex - 1] = -1
            this[lastIndex] = -39
        }
        link.turn(emoji, listOf(EtaAttachment.Image("a.jpg", jpeg), EtaAttachment.Image("b.jpg", jpeg),
            EtaAttachment.Text("notes.txt", "я".repeat(32 * 1024))))
        val content = wire.last().getJSONObject("params").getJSONArray("prompt").getJSONObject(0).getString("text")
        assertTrue(content.startsWith(context))
        assertTrue(content.endsWith(emoji))
    }

    @Test fun apiKeepsTheWholeContextAndQuotedRequestAlongsideAnAttachment() = runBlocking {
        val context = etaExtraTurnContext(emoji, null, null)
        val tools = object : EtaTools {
            override val specs = emptyList<EtaToolSpec>()
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult = error("Unexpected tool")
        }
        val provider = EtaProvider { _, messages, _, _ ->
            assertEquals(context, messages.getJSONObject(1).getString("content"))
            val content = messages.getJSONObject(messages.length() - 1).getString("content")
            assertTrue(content.startsWith(quote.promptWith(cyrillic)))
            assertTrue("file contents" in content)
            JSONObject().put("content", "ok").put("finish_reason", "stop")
        }
        val config = EtaConfig("", "test/codex", EtaProviderId.CODEX, EtaCodexSession("account", "subject", "test-token", "test-refresh", Long.MAX_VALUE))
        val result = EtaAgent(tools, "system", codex = provider).run(config, emptyList(), cyrillic, "",
            listOf(EtaAttachment.Text("notes.txt", "file contents")), extraContext = context, quote = quote, onTranscript = {}, onEvent = {})
        assertEquals("ok", result)
    }
}
