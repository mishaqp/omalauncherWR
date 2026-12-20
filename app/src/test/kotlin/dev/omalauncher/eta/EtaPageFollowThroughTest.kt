package dev.omalauncher.eta

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaPageFollowThroughTest {
    private val file = "eta-3279419e-ad70-42a4-be88-afca841cfbc2.owl"
    private val request = "создай новый рабочий стол в точь точь такой, используй kwgt owl, итд итп чтоб было в точь точь как на картинке"
    private val promise = "Вижу картинку. Создам отдельный тёмный экран с карточками, точечной сеткой и нижней панелью; для виджета также использую KWGT. Существующие страницы не трогаю."
    private val image = EtaAttachment.Image("screen.jpg", byteArrayOf(-1, -40, -1, -39))
    private val config = EtaConfig("", "test", EtaProviderId.CODEX, EtaCodexSession("account", "user", "access", "refresh", Long.MAX_VALUE))
    private fun answer(text: String) = JSONObject().put("finish_reason", "stop").put("content", text)
    private fun call(id: String, tool: String, args: JSONObject = JSONObject()) = JSONObject().put("finish_reason", "tool_calls")
        .put("tool_calls", JSONArray().put(JSONObject().put("id", id).put("type", "function")
            .put("function", JSONObject().put("name", tool).put("arguments", args.toString()))))
    private fun writeArgs(target: String = file) = JSONObject().put("file", target).put("source", "face { Clock {} }")
    private fun list(ready: Boolean = true) = EtaToolResult(JSONObject().put("selected", JSONObject.NULL)
        .put("layoutReady", ready).put("creationFile", file).toString())

    private inner class Fixture(
        private val listResult: EtaToolResult = list(),
        private val writeResult: EtaToolResult = EtaToolResult(JSONObject().put("status", "compiled_and_saved").put("file", file).toString()),
    ) {
        val executed = mutableListOf<String>()
        val offered = mutableListOf<List<String>>()
        val inputs = mutableListOf<JSONArray>()
        var transcript = emptyList<EtaMessage>()
        val tools = object : EtaTools {
            override val specs = listOf("launcher_state", "owl_list", "owl_write", "kwgt_begin").map { EtaToolSpec(it, it, JSONObject()) }
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                executed.add(name)
                return when (name) {
                    "launcher_state" -> EtaToolResult("""{"home":{}}""")
                    "owl_list" -> listResult
                    else -> writeResult
                }
            }
        }
        suspend fun run(
            prompt: String = request,
            confirmed: Boolean = false,
            history: List<EtaMessage> = emptyList(),
            attachments: List<EtaAttachment> = listOf(image),
            quote: EtaQuote? = null,
            replies: List<JSONObject>,
            control: EtaApiControl? = null,
        ): String {
            val provider = EtaProvider { _, messages, definitions, _ ->
                inputs += JSONArray(messages.toString())
                offered += (0 until definitions.length()).map { definitions.getJSONObject(it).getJSONObject("function").getString("name") }
                replies[inputs.lastIndex]
            }
            return EtaAgent(tools, "Test agent", codex = provider).run(config, history, prompt, "Home", attachments = attachments,
                confirmedHomeContinuation = confirmed, quote = quote, control = control, onTranscript = { transcript = it }) {}
        }
    }

    @Test fun aPlanIsNotAWorkspaceMutationAndDoesNotInterruptAnOwlCreation() = runBlocking {
        val session = Fixture()
        val result = session.run(control = EtaApiControl(), replies = listOf(
            call("list", "owl_list"),
            call("plan", ETA_PLAN, JSONObject().put("pending", JSONArray().put("Create the new face"))),
            answer(promise),
            call("write", "owl_write", writeArgs()),
            answer("Готово"),
        ))
        assertEquals("Готово", result)
        assertEquals(listOf("owl_list", "owl_write"), session.executed)
        assertEquals(listOf("owl_write"), session.offered[3])
    }

    @Test fun anExplicitRequestCanFinishOnePromisedNewFaceAndItsRemainingRequestedWork() = runBlocking {
        val f = Fixture()
        val text = f.run(replies = listOf(call("read", "launcher_state"), call("list", "owl_list"), answer(promise),
            call("write", "owl_write", writeArgs()), call("kwgt", "kwgt_begin"), answer("Сохранено.")))
        assertEquals("Сохранено.", text)
        assertEquals(listOf("launcher_state", "owl_list", "owl_write", "kwgt_begin"), f.executed)
        assertEquals(listOf("owl_write"), f.offered[3])
        assertTrue("kwgt_begin" in f.offered[4])
        assertTrue("Only successful inspection" in f.inputs[3].toString())
        assertFalse("Only successful inspection" in f.inputs[4].toString())
        assertFalse(f.transcript.any { it.text == promise || it.role == "system" })
        assertEquals(1, (0 until f.inputs[3].length()).count { f.inputs[3].getJSONObject(it).getString("role") == "user" })
    }

    @Test fun noRetryAfterMutationUnknownAttemptErrorOrUnreadyHome() = runBlocking {
        for (first in listOf("kwgt_begin", "unknown", "owl_write")) {
            val f = Fixture()
            assertEquals(promise, f.run(replies = listOf(call("prior", first), call("list", "owl_list"), answer(promise))))
            assertEquals(3, f.inputs.size)
        }
        for (result in listOf(EtaToolResult("error", isError = true), list(false), EtaToolResult("{}"))) {
            val f = Fixture(result)
            assertEquals(promise, f.run(replies = listOf(call("list", "owl_list"), answer(promise))))
            assertEquals(2, f.inputs.size)
        }
    }

    @Test fun pageFollowThroughUsesTheCurrentRequestAndSendsItsQuoteAsContext() = runBlocking {
        val original = requireNotNull(etaQuote(listOf(EtaMessage("user", "Создай новую страницу по фото")), 0))
        val create = Fixture()
        val prompt = "Создай новую страницу с часами"
        assertEquals("Готово", create.run(prompt, attachments = emptyList(), quote = original,
            replies = listOf(call("list", "owl_list"), answer(promise), call("write", "owl_write", writeArgs()), answer("Готово"))))
        assertEquals(listOf("owl_list", "owl_write"), create.executed)
        assertEquals(original.promptWith(prompt), create.inputs.first().getJSONObject(2).getString("content"))

        val explain = Fixture()
        assertEquals(promise, explain.run("Только объясни", quote = original,
            replies = listOf(call("list", "owl_list"), answer(promise))))
        assertEquals(listOf("owl_list"), explain.executed)
    }

    @Test fun directRequestsAndConfirmedContinuationsOnlyWithAFinalPromise() = runBlocking {
        val cases = listOf(
            "Create a separate Home page" to "I'll create a separate Home page.",
            "Создай новую страницу с часами" to "Создам новую страницу с часами.",
        )
        for ((prompt, text) in cases) {
            val f = Fixture()
            assertEquals("Need a choice", f.run(prompt, replies = listOf(call("list", "owl_list"), answer(text), answer("Need a choice"))))
            assertEquals(3, f.inputs.size)
        }
        val missing = Fixture()
        assertEquals(promise, missing.run(attachments = emptyList(), replies = listOf(call("list", "owl_list"), answer(promise))))
        val f = Fixture()
        assertEquals("Опишите макет", f.run("продолжай", true, replies = listOf(call("list", "owl_list"), answer(promise), answer("Опишите макет"))))
        for (prompt in listOf("продолжай", "How would I create a new Home page?", "Don't create a new Home page",
            "Create a new page in my website", "Show my Home page", "Создай новую страницу, но пока ничего не меняй")) {
            val no = Fixture()
            assertEquals(promise, no.run(prompt, history = listOf(EtaMessage("user", request)), replies = listOf(call("list", "owl_list"), answer(promise))))
            assertEquals(2, no.inputs.size)
        }
        for (text in listOf("Уже создал страницу.", "Сделаю отдельный экран. Какой фон?", "Сделаю, когда у меня будет изображение.",
            "Сделаю отдельный экран, но сначала нужен ваш выбор.", "I could create a new Home page if you upload the image.")) {
            val no = Fixture()
            assertEquals(text, no.run(replies = listOf(call("list", "owl_list"), answer(text))))
            assertEquals(2, no.inputs.size)
        }
    }

    @Test fun correctiveBatchCannotEditAnotherWidgetOrRunUnrelatedTools() = runBlocking {
        val calls = listOf(call("bad", "owl_write", writeArgs("existing.owl")), call("bad", "kwgt_begin"),
            call("bad", "owl_write", writeArgs().put("base_sha256", "0".repeat(64))),
            call("one", "owl_write", writeArgs()).apply { getJSONArray("tool_calls").put(call("two", "kwgt_begin").getJSONArray("tool_calls").get(0)) })
        for (bad in calls) {
            val f = Fixture()
            f.run(replies = listOf(call("list", "owl_list"), answer(promise), bad, answer("I could not create it.")))
            assertEquals(listOf("owl_list"), f.executed)
            assertTrue(f.offered.last().isEmpty())
            assertTrue(f.transcript.filter { it.role == "tool" }.drop(1).all { !JSONObject(it.text).getBoolean("ok") })
        }
    }

    @Test fun failedOrUnconfirmedCorrectiveWriteCannotRunAnotherTool() = runBlocking {
        for (result in listOf(EtaToolResult("not saved", true), EtaToolResult("{}"))) {
            val f = Fixture(writeResult = result)
            assertEquals("Home did not confirm the write.", f.run(replies = listOf(call("list", "owl_list"),
                answer(promise), call("write", "owl_write", writeArgs()), answer("Home did not confirm the write."))))
            assertTrue(f.offered.last().isEmpty())
            assertEquals(listOf("owl_list", "owl_write"), f.executed)
        }
    }

    @Test fun longInspectionCanFinishButRefusalsAndSecondPromisesStopFollowThrough() = runBlocking {
        val full = Fixture()
        val run = (1..24).map { call("r$it", "owl_list", JSONObject().put("page", it)) } +
            listOf(answer(promise), call("write", "owl_write", writeArgs()), answer("Готово"))
        assertEquals("Готово", full.run(replies = run))
        assertEquals(1, full.executed.count { it == "owl_write" })
        val refused = Fixture()
        assertEquals(promise, refused.run(replies = listOf(call("list", "owl_list"), answer(promise).put("refusal", true))))
        val once = Fixture()
        assertTrue(runCatching { once.run(replies = listOf(call("list", "owl_list"), answer(promise), answer(promise))) }
            .exceptionOrNull() is EtaPageNotCreated)
        assertFalse(once.transcript.any { it.text == promise })
        assertEquals(3, once.inputs.size)
        assertEquals(listOf("owl_list"), once.executed)
    }
}
