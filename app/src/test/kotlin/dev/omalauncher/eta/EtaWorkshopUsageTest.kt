package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaWorkshopUsageTest {
    @get:Rule val folder = TemporaryFolder()

    private val thread = "0be3138e-c821-448d-8f4d-6afc19051ed9"
    private val model = EtaWorkshopModel.Api("CODEX:example", "Example")
    private val frames = mutableListOf<JSONObject>()

    private fun reply(link: EtaConsoleProtocol, result: String) {
        val id = frames.last().getInt("id")
        link.read("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
    }

    @Test fun cliUsageIsOneSnapshotFromTheActiveEphemeralThread() {
        val meter = EtaWorkshopUsageMeter()
        val link = EtaLocalCodexProtocol(workshopOnly = true) { frames += JSONObject(it) }
        link.onWorkshopUsage = meter::snapshot
        link.open(null, "/root", "")
        reply(link, "{}")
        reply(link, """{"thread":{"id":"$thread"},"approvalPolicy":"never","sandbox":{"type":"readOnly"}}""")
        link.turn("Build", emptyList())
        reply(link, """{"turn":{"id":"turn-1"}}""")
        fun report(total: Long, owner: String = thread, turn: String = "turn-1") {
            link.read("""{"method":"thread/tokenUsage/updated","params":{"threadId":"$owner","turnId":"$turn",
                "tokenUsage":{"last":{"totalTokens":15},"total":{"totalTokens":$total,
                "inputTokens":23,"outputTokens":7,"cachedInputTokens":9}}}}""")
        }
        report(500, "foreign")
        report(500, turn = "stale")
        assertEquals(EtaWorkshopUsage(), meter.usage)
        meter.sent()
        report(15)
        report(30)
        report(30)
        report(10)
        meter.sent()
        assertEquals(EtaWorkshopUsage(1, 1, 30, EtaTokenBreakdown(23, 7, 9)), meter.usage)
    }

    @Test fun acpUsageComesOnlyFromThePromptResponse() {
        val meter = EtaWorkshopUsageMeter()
        val link = EtaQwenProtocol { frames += JSONObject(it) }
        link.onWorkshopUsage = meter::snapshot
        link.open(null, "/root", "")
        reply(link, """{"protocolVersion":1}""")
        reply(link, """{"sessionId":"$thread","usage":{"totalTokens":800}}""")
        link.turn("Build", emptyList())
        meter.sent()
        link.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"$thread",
            "update":{"sessionUpdate":"usage_update","used":1000,"size":8000}}}""")
        assertEquals(EtaWorkshopUsage(requests = 1), meter.usage)
        reply(link, """{"stopReason":"max_tokens","usage":{"inputTokens":32,"outputTokens":15,"cachedReadTokens":19}}""")
        assertEquals(EtaWorkshopUsage(1, 1, 47, EtaTokenBreakdown(32, 15, 19)), meter.usage)
    }

    @Test fun incompleteReportsDoNotCreateEstimatedCounts() {
        val meter = EtaWorkshopUsageMeter()
        meter.sent()
        for (invalid in listOf("""{"totalTokens":"50"}""", """{"inputTokens":25}""", """{"totalTokens":2.5}""",
            """{"totalTokens":-1}""", """{"totalTokens":9223372036854775807}""")) meter.snapshot(JSONObject(invalid))
        assertEquals(EtaWorkshopUsage(requests = 1), meter.usage)
        meter.snapshot(JSONObject("""{"inputTokens":8,"outputTokens":1,"cachedInputTokens":50}"""))
        assertEquals(EtaTokenBreakdown(8, 1, null), meter.usage.breakdown)
        meter.response(null, null)
        meter.response(19, null)
        assertEquals(EtaWorkshopUsage(3, 2, 28), meter.usage)
        meter.response(0, null)
        assertEquals(EtaWorkshopUsage(4, 3, 28), meter.usage)
    }

    @Test fun unmeasuredLegacyDraftsOpenAndLargeLocalTotalsSurviveReload() {
        val directory = folder.newFolder()
        val files = EtaWorkshopFiles(directory, folder.newFolder())
        val draft = files.fresh(EtaWorkshopKind.Game)
        val file = directory.resolve("${draft.id}.json")
        file.writeText(Versioned.write(1, draft.encode()))
        assertEquals(draft, files.open(draft.id))
        val row = EtaWorkshopUsage(1, 1, 1_700_000_000L, EtaTokenBreakdown(1_600_000_000L, 100_000_000, 99))
        val saved = files.save(draft.copy(usage = row + row))
        assertEquals(3_400_000_000L, saved.usage.tokens)
        assertEquals(saved, files.open(saved.id))
        val bad = draft.encode().put("usage", JSONObject("""{"requests":1,"reports":2,"tokens":100}"""))
        file.writeText(Versioned.write(2, bad))
        assertEquals(draft, files.open(draft.id))
    }

    @Test fun apiResponsesAndRepairsAreCountedBeforeCompilerRejection() = runBlocking {
        val session = EtaCodexSession("test", "subject", "synthetic-token", "synthetic-refresh", Long.MAX_VALUE)
        val config = EtaConfig("", "test/codex", EtaProviderId.CODEX, session)
        val records = mutableListOf<EtaWorkshopUsage>()
        val provider = EtaProvider { _, messages, tools, _ ->
            assertFalse(messages.toString().contains(ETA_USAGE))
            assertEquals(0, tools.length())
            JSONObject().put("content", "invalid draft").put("finish_reason", "stop")
                .put(ETA_TOKENS, 100).put(ETA_USAGE, EtaTokenBreakdown(90, 10, 40).encode())
        }
        val error = runCatching {
            etaWorkshopReply { _, _ ->
                trackEtaWorkshopUsage({ records += it }) { meter ->
                    EtaAgent(EtaWorkshopNoTools, "Widget", codex = provider, onUsage = meter::response)
                        .run(config, emptyList(), "Build") {}
                }
            }
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertEquals(2, records.size)
        assertEquals(EtaWorkshopUsage(2, 2, 200, EtaTokenBreakdown(180, 20, 80)), records.reduce(EtaWorkshopUsage::plus))
    }

    @Test fun stoppedWorkKeepsCountsLocalToTheProjectAndRemixesStartFresh() = runBlocking {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val session = EtaWorkshopSession(files, this)
        val source = """widget "Status" { Text { text: "Ready" } }"""
        val project = files.save(files.fresh(EtaWorkshopKind.Widget).copy(source = source, title = "Status"))
        session.load()
        val other = session.newProject(EtaWorkshopKind.Game)
        val started = CompletableDeferred<Unit>()
        val job = session.send(project.id, model, "Build", { EtaRunLease(CompletableDeferred(true), {}) {} }) { draft, _, _ ->
            suspend fun record(row: EtaWorkshopUsage) = session.recordUsage(draft.id, row)
            trackEtaWorkshopUsage(::record) { it.response(11, null) }
            trackEtaWorkshopUsage(::record) {
                it.response(23, null)
                started.complete(Unit)
                awaitCancellation()
            }
        }!!
        withTimeout(3_000) { started.await() }
        assertEquals(EtaWorkshopUsage(1, 1, 11), files.open(project.id)?.usage)
        session.stop(project.id)
        withTimeout(3_000) { job.join() }
        val saved = files.open(project.id)!!
        assertEquals(EtaWorkshopMessageKind.Stopped, saved.messages.last().kind)
        assertEquals(EtaWorkshopUsage(2, 2, 34), saved.usage)
        assertEquals(saved.usage, session.state(project.id)?.project?.usage)
        assertEquals(EtaWorkshopUsage(), session.remix(saved).usage)
        assertEquals(EtaWorkshopUsage(), files.open(other.id)?.usage)
        session.recordUsage(project.id, EtaWorkshopUsage(1, 1, 50))
        assertEquals(saved, files.open(project.id))
    }
}
