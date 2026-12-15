package dev.omalauncher.eta

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaLocalCodexRuntimeTest {
    private val chat = "1737e80a-7285-49c7-aec9-485abc5adff1"
    private val thread = "55555555-2222-4333-8444-555555555555"

    private fun driver(timeout: Long = 15_000, idleTimeout: Long = 30_000, launch: (String) -> Process) =
        EtaLocalCodexRuntime({ true }, launch, { it.destroyForcibly() }, timeout, idleTimeout)

    private suspend fun EtaLocalCodexRuntime.ask(
        cwd: String? = null,
        agent: EtaConsoleAgent = EtaConsoleAgent.Codex,
        steering: ReceiveChannel<EtaLocalSteerRequest>? = null,
        onEvent: suspend (EtaLocalCodexEvent) -> Unit = {},
        onAccepted: (suspend (EtaCodexReadback) -> Unit)? = null,
        approve: suspend (EtaLocalCodexEvent.Approval) -> Boolean = { fail("Unexpected approval"); false },
    ) = run(chat, null, cwd, "Help with this project.", "Hello", emptyList(),
        onEvent = onEvent, approve = approve, agent = agent, steering = steering, onAccepted = onAccepted)

    @Test fun aClosedThreadDoesNotWaitForTheStillRunningServerOrResendTheTurn() = runBlocking {
        checkMissingCompletion("thread/closed")
    }

    @Test fun anIdleThreadCanReturnItsSavedFinalAnswerWithoutClosingOrRepeatingTheTurn() = runBlocking {
        checkMissingCompletion("thread/status/changed")
    }

    private suspend fun checkMissingCompletion(notification: String) {
        val calls = Files.createTempFile("eta-closed-thread", ".jsonl").toFile()
        try {
            val session = EtaLocalCodexRuntime({ true }, {
                ProcessBuilder("python3", "-u", "-c", """
                    import json, sys
                    def send(o): print(json.dumps(o), flush=True)
                    for line in sys.stdin:
                        req=json.loads(line)
                        method=req.get("method")
                        with open(sys.argv[1],"a") as out: print(line.strip(),file=out)
                        if method=="initialize": send({"id":req["id"],"result":{}})
                        if method=="thread/start": send({"id":req["id"],"result":{"thread":{"id":"$thread"}}})
                        if method=="turn/start":
                            send({"id":req["id"],"result":{"turn":{"id":"active","status":"inProgress"}}})
                            params={"threadId":"$thread"}
                            if "$notification"=="thread/status/changed": params["status"]={"type":"idle"}
                            send({"method":"$notification","params":params})
                        if method=="thread/turns/list":
                            assert req["params"]["threadId"]=="$thread"
                            item={"type":"agentMessage","phase":"final_answer","text":"Saved answer"}
                            row={"id":"active","status":"completed","itemsView":"full","items":[item]}
                            send({"id":req["id"],"result":{"data":[row]}})
                """.trimIndent(), calls.path).start()
            }, { it.destroyForcibly() })
            val events = mutableListOf<EtaLocalCodexEvent>()
            val result = withTimeoutOrNull(4500) { session.ask(onEvent = { events += it }) }
            assertEquals("Saved answer", result)
            assertEquals(if (notification == "thread/closed") 1 else 0, events.count { it == EtaLocalCodexEvent.CheckingReply })
            val requests = calls.readLines().map(::JSONObject)
            assertEquals(if (notification == "thread/closed") 2 else 1, requests.count { it.optString("method") == "initialize" })
            assertEquals(listOf("Hello"), sentPrompts(requests))
            assertEquals(1, requests.count { it.optString("method") == "thread/turns/list" })
            assertFalse(requests.any { it.optString("method") == "turn/interrupt" })
        } finally {
            calls.delete()
        }
    }

    @Test fun aLostReplyIsReadByTurnIdWithoutRepeatingTheTask() = runBlocking {
        val dir = Files.createTempDirectory("eta-codex-readback").toFile()
        try {
            for (scenario in listOf("completed", "other", "failed", "inProgress", "commentary", "unsupported")) {
                val calls = File(dir, "$scenario.jsonl")
                fun session() = driver {
                    ProcessBuilder("python3", "-u", "-c", """
                        import json, sys
                        scenario, thread, path = sys.argv[1:]
                        def reply(req, value):
                            print(json.dumps({'id':req['id'], 'result':value}), flush=True)
                        for line in sys.stdin:
                            with open(path, 'a') as log:
                                log.write(line)
                            req = json.loads(line)
                            method = req['method']
                            if method == 'initialize':
                                reply(req, {})
                            elif method == 'thread/resume':
                                reply(req, {'thread':{'id':thread}})
                            elif method == 'turn/start':
                                reply(req, {'turn':{'id':'current'}})
                                break
                            elif method == 'thread/turns/list':
                                assert req['params'] == {'threadId':thread, 'sortDirection':'desc', 'limit':1, 'itemsView':'full'}
                                if scenario == 'unsupported':
                                    print(json.dumps({'id':req['id'], 'error':{'code':-32601}}), flush=True)
                                    break
                                item = {'type':'agentMessage','phase':'commentary' if scenario == 'commentary' else 'final_answer','text':'saved'}
                                status = scenario if scenario in ('failed','inProgress') else 'completed'
                                reply(req, {'data':[{'id':'older' if scenario == 'other' else 'current',
                                    'status':status, 'itemsView':'full', 'items':[item]}]})
                    """.trimIndent(), scenario, thread, calls.path).start()
                }
                val events = mutableListOf<EtaLocalCodexEvent>()
                val accepted = mutableListOf<EtaCodexReadback>()
                val result = runCatching {
                    withTimeout(7000) {
                        session().run(chat, thread, dir.path, "Help", "Do it once", emptyList(),
                            onEvent = { events.add(it) }, approve = { false }, retainSession = true, onAccepted = { accepted += it })
                    }
                }
                assertEquals(listOf(EtaCodexReadback(thread, "current")), accepted)
                assertEquals(1, events.count { it == EtaLocalCodexEvent.CheckingReply })
                assertTrue(events.none { it is EtaLocalCodexEvent.TurnRetry })
                if (scenario == "completed") {
                    assertEquals("saved", result.getOrThrow())
                    assertEquals(EtaLocalCodexEvent.Done("saved"), events.last())
                } else {
                    assertEquals("process_exited", (result.exceptionOrNull() as EtaLocalCodexFailure).reason)
                    assertFalse(events.any { it is EtaLocalCodexEvent.Done })
                }
                val requests = calls.readLines().map(::JSONObject)
                assertEquals(listOf("Do it once"), sentPrompts(requests))
                assertEquals(1, requests.count { it.optString("method") == "thread/turns/list" })
                if (scenario == "completed") {
                    val restored = session().readSavedReply(chat, dir.path, accepted.single())
                    assertEquals(EtaLocalCodexEvent.Done("saved"), restored)
                    val wrongTurn = accepted.single().copy(turn = "different")
                    assertNull(session().readSavedReply(chat, dir.path, wrongTurn))
                    assertEquals(List(2) { listOf("initialize", "initialized", "thread/turns/list") }.flatten(),
                        calls.readLines().drop(requests.size).map { JSONObject(it).getString("method") })
                }
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun readbackRejectsInvalidCheckpointsAndStopsAnUnresponsiveReader() = runBlocking {
        var reader: Process? = null
        val runtime = driver(100) { ProcessBuilder("sleep", "20").start().also { reader = it } }
        assertNull(runtime.readSavedReply(chat, "/root", EtaCodexReadback("invalid", "turn")))
        assertNull(runtime.readSavedReply(chat, "/root", EtaCodexReadback(thread, "bad\nturn")))
        assertNull(reader)
        assertNull(withTimeout(7_500) { runtime.readSavedReply(chat, "/root", EtaCodexReadback(thread, "turn")) })
        assertFalse(requireNotNull(reader).isAlive)
    }

    @Test fun compactsTheSavedThreadWithoutSendingAChatPrompt() = runBlocking {
        val directory = Files.createTempDirectory("eta-thread-compaction").toFile()
        try {
            val calls = File(directory, "calls.txt")
            val runtime = driver { command ->
                assertTrue(command.contains("'codex' 'app-server'"))
                ProcessBuilder("python3", "-u", "-c", """
                    import json, sys
                    thread = sys.argv[1]
                    turn = 'compact-turn'
                    item = {'id': 'compact-item', 'type': 'contextCompaction'}
                    def event(method, params):
                        print(json.dumps({'method': method, 'params': params}), flush=True)
                    def ack(msg, result):
                        print(json.dumps({'id': msg['id'], 'result': result}), flush=True)
                    for line in sys.stdin:
                        msg = json.loads(line)
                        method = msg['method']
                        if method == 'initialized':
                            continue
                        with open(sys.argv[2], 'a') as calls:
                            calls.write(method + '\n')
                        if method == 'initialize':
                            ack(msg, {'userAgent': 'codex-test'})
                        elif method == 'thread/resume':
                            assert msg['params']['threadId'] == thread
                            assert 'developerInstructions' not in msg['params']
                            ack(msg, {'thread': {'id': thread}})
                        elif method == 'thread/compact/start':
                            assert msg['params'] == {'threadId': thread}
                            event('turn/started', {'threadId': thread, 'turn': {'id': turn, 'status': 'inProgress'}})
                            event('item/started', {'threadId': thread, 'turnId': turn, 'item': item})
                            ack(msg, {})
                            event('item/completed', {'threadId': thread, 'turnId': turn, 'item': item})
                            event('turn/completed', {'threadId': thread, 'turn': {'id': turn, 'status': 'completed'}})
                        else:
                            raise AssertionError(method)
                """.trimIndent(), thread, calls.path).start()
            }
            withTimeout(7_500) { runtime.compactCodex(chat, thread, directory.path) }
            assertEquals(listOf("initialize", "thread/resume", "thread/compact/start"),
                if (calls.exists()) calls.readLines() else emptyList<String>())
        } finally { directory.deleteRecursively() }
    }

    @Test fun optionsUseTheArchAgentAndSettingsReachItsNextTurn() = runBlocking {
        val directory = Files.createTempDirectory("eta-arch-options").toFile()
        try {
            val recorded = File(directory, "turn.json")
            val runtime = driver { command ->
                assertTrue(command.contains("'codex' 'app-server'"))
                ProcessBuilder("python3", "-u", "-c", """
                    import json, pathlib, sys
                    for line in sys.stdin:
                        m = json.loads(line)
                        name, rpc = m['method'], m.get('id')
                        if name == 'initialize':
                            result = {'userAgent': 'codex-test'}
                        elif name == 'config/read':
                            result = {'config': {'model': 'gpt-test'}}
                        elif name == 'model/list':
                            result = {'data': [{'model': 'gpt-test', 'displayName': 'Local test',
                                'serviceTiers': [{'id': 'priority', 'name': 'Fast'}],
                                'supportedReasoningEfforts': [{'reasoningEffort': 'ultra'}]}]}
                        elif name == 'thread/start':
                            result = {'thread': {'id': sys.argv[1]}, 'model': 'gpt-test'}
                        elif name == 'turn/start':
                            pathlib.Path(sys.argv[2]).write_text(json.dumps(m['params']))
                            sys.exit(34)
                        else:
                            continue
                        print(json.dumps({'id': rpc, 'result': result}), flush=True)
                """.trimIndent(), thread, recorded.path).start()
            }
            val catalogue = withTimeout(7_500) { runtime.options(directory.path, EtaConsoleAgent.Codex) }
            assertEquals("gpt-test", catalogue.current.model)
            assertTrue(catalogue.contains(EtaConsoleSettings("gpt-test", "ultra", "priority")))
            assertFalse(recorded.exists())
            try {
                withTimeout(7_500) {
                    runtime.run(chat, null, directory.path, "", "Hello", emptyList(),
                        onEvent = {}, approve = { error("Unexpected approval") },
                        settings = EtaConsoleSettings("gpt-test", "ultra", "priority"))
                }
                error("The recording fixture did not exit")
            } catch (failure: EtaLocalCodexFailure) {
                assertEquals("process_exited", failure.reason)
            }
            val sent = org.json.JSONObject(recorded.readText())
            assertEquals("gpt-test", sent.getString("model"))
            assertEquals("ultra", sent.getString("effort"))
            assertEquals("priority", sent.getString("serviceTier"))
            assertEquals("Hello", sent.getJSONArray("input").getJSONObject(0).getString("text"))
        } finally { directory.deleteRecursively() }
    }

    @Test fun mikaQwenReadsAndAppliesSessionReasoningWithToolsDisabledInBothProcesses() = runBlocking {
        val directory = Files.createTempDirectory("eta-mika-qwen-options").toFile()
        try {
            val recorded = File(directory, "reasoning.txt")
            var starts = 0
            val runtime = driver { command ->
                starts++
                assertTrue(command.contains("'qwen' '--acp' '--core-tools=__omalauncher_visual_no_tools__'"))
                assertTrue(command.contains("'--allowed-mcp-server-names=__omalauncher_visual_no_servers__'"))
                ProcessBuilder("python3", "-u", "-c", """
                    import json, pathlib, sys
                    session = sys.argv[1]
                    current = 'medium'
                    for line in sys.stdin:
                        m = json.loads(line)
                        name, rpc = m['method'], m.get('id')
                        if name == 'initialize':
                            result = {'protocolVersion': 1}
                        elif name in ['session/new', 'session/set_config_option']:
                            if name == 'session/set_config_option':
                                assert m['params']['configId'] == 'reasoning_effort'
                                current = m['params']['value']
                                pathlib.Path(sys.argv[2]).write_text(current)
                            result = {'sessionId': session, 'configOptions': [{'id': 'reasoning_effort',
                                'category': 'thought_level', 'type': 'select', 'currentValue': current,
                                'options': [{'value': 'medium'}, {'value': 'high'}]}]}
                        elif name == 'session/prompt':
                            assert current == 'high'
                            print(json.dumps({'jsonrpc': '2.0', 'method': 'session/update', 'params': {'sessionId': session,
                                'update': {'sessionUpdate': 'agent_message_chunk', 'content': {'type': 'text', 'text': 'Confirmed'}}}}))
                            result = {'stopReason': 'end_turn'}
                        else:
                            continue
                        print(json.dumps({'jsonrpc': '2.0', 'id': rpc, 'result': result}), flush=True)
                """.trimIndent(), thread, recorded.path).start()
            }
            assertEquals(listOf("medium", "high"), withTimeout(7_500) {
                runtime.options(directory.path, EtaConsoleAgent.Qwen, workshopOnly = true).etaArchReasoningLevels()
            })
            assertFalse(recorded.exists())
            val request = etaArchRequest(chat, "qwen", "Hello", reasoning = "high")!!
            val result = withTimeout(7_500) {
                runtime.run(chat, null, directory.path, "", request.prompt, request.attachments,
                    onEvent = {}, approve = { error("Unexpected approval") }, agent = request.agent,
                    settings = request.settings, workshopOnly = true, onAccepted = { fail("Unexpected Codex checkpoint") })
            }
            assertEquals("Confirmed", result)
            assertEquals("high", recorded.readText())
            assertEquals(2, starts)
        } finally { directory.deleteRecursively() }
    }

    @Test fun routesExplicitFullAccessAndLegacyRestoreToTheIntendedChat() = runBlocking {
        val dir = Files.createTempDirectory("eta-permissions").toFile()
        try {
            val recorded = File(dir, "request.json")
            suspend fun firstRequest(resume: String?, legacy: Boolean = false, full: Boolean = false): org.json.JSONObject {
                recorded.delete()
                val runtime = driver {
                    ProcessBuilder("python3", "-u", "-c", """
                        import json, pathlib, sys
                        for line in sys.stdin:
                            msg = json.loads(line)
                            if msg.get('method') == 'initialize':
                                print(json.dumps({'id':msg['id'],'result':{'userAgent':'test'}}), flush=True)
                            elif msg.get('method') != 'initialized':
                                pathlib.Path(sys.argv[1]).write_text(json.dumps(msg))
                                sys.exit(27)
                    """.trimIndent(), recorded.path).start()
                }
                val failure = try {
                    withTimeout(8_000) {
                        runtime.run(chat, resume, "/root", "Resume this project.", "Hello", emptyList(),
                            onEvent = {}, approve = { error("Unexpected approval") }, inheritApprovalOnResume = legacy, fullAccess = full)
                    }
                    error("Expected fixture to exit")
                } catch (e: EtaLocalCodexFailure) { e }
                assertEquals("process_exited", failure.reason)
                return org.json.JSONObject(recorded.readText())
            }
            for (resume in listOf(null, thread)) {
                for (full in listOf(false, true)) {
                    val request = firstRequest(resume, legacy = full && resume != null, full = full)
                    assertEquals(if (resume == null) "thread/start" else "thread/resume", request.getString("method"))
                    val params = request.getJSONObject("params")
                    if (resume != null) assertEquals(thread, params.getString("threadId"))
                    if (full) {
                        assertEquals("never", params.getString("approvalPolicy"))
                        assertEquals("danger-full-access", params.getString("sandbox"))
                    } else {
                        assertFalse(params.has("approvalPolicy"))
                        assertFalse(params.has("sandbox"))
                    }
                }
            }
            val restore = firstRequest(thread, legacy = true)
            assertEquals("thread/start", restore.getString("method"))
            val probe = restore.getJSONObject("params")
            assertTrue(probe.getBoolean("ephemeral"))
            assertFalse(probe.has("approvalPolicy") || probe.has("sandbox"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun startupFailuresAreSpecificAndDoNotIncludeStderr() = runBlocking {
        for ((code, reason) in listOf(127 to "codex_missing", 72 to "workspace_missing", 73 to "lock_unavailable", 75 to "thread_busy", 1 to "process_exited")) {
            val runtime = driver { ProcessBuilder("/bin/sh", "-c", "echo 'secret@example.test' >&2; exit $code").start() }
            val failure = try { runtime.ask(); error("Expected failure") } catch (e: EtaLocalCodexFailure) { e }
            assertEquals(reason, failure.reason)
            assertFalse(failure.toString().contains("secret"))
        }

    }

    @Test fun badCwdAndStoppedGuestNeverSpawnAProcess() = runBlocking {
        val noStart: (String) -> Process = { throw AssertionError("Unexpected process") }
        val invalid = try { driver(launch = noStart).ask("~"); error("Expected failure") } catch (e: EtaLocalCodexFailure) { e }
        assertEquals("workspace_missing", invalid.reason)
        val stopped = EtaLocalCodexRuntime({ false }, noStart, { fail("Unexpected cleanup") }, 200)
        val unavailable = try { stopped.ask(); error("Expected failure") } catch (e: EtaLocalCodexFailure) { e }
        assertEquals("linux_stopped", unavailable.reason)
    }

    @Test fun initializationTimesOutAndClosingChatOnlyStopsItsOwnedProcess() = runBlocking {
        val sibling = ProcessBuilder("sleep", "20").start()
        try {
            var timed: Process? = null
            val timeout = driver(100) { ProcessBuilder("sleep", "20").start().also { timed = it } }
            val failure = try { timeout.ask(); error("Expected timeout") } catch (e: EtaLocalCodexFailure) { e }
            assertEquals("startup_timeout", failure.reason)
            assertFalse(timed!!.isAlive)
            val started = CompletableDeferred<Process>()
            val runtime = driver { ProcessBuilder("sleep", "20").start().also { started.complete(it) } }
            val active = launch { runtime.ask() }
            val owned = withTimeout(3_000) { started.await() }
            active.cancelAndJoin()
            assertFalse(owned.isAlive)
            assertTrue(sibling.isAlive)
        } finally { sibling.destroyForcibly() }
    }

    @Test fun threadIsPersistedBeforeTurnAndProcessIsClosedBeforeReturn() = runBlocking {
        val dir = Files.createTempDirectory("eta-stdio").toFile()
        try {
            val ready = File(dir, "stored")
            val exited = File(dir, "closed")
            val runtime = driver { ProcessBuilder("python3", "-u", "-c", """
                import json, sys, pathlib
                thread = '$thread'
                turn = 'turn-1'
                def send(o): print(json.dumps(o), flush=True)
                def reply(o, result): send({'id':o['id'], 'result':result})
                for line in sys.stdin:
                    o=json.loads(line)
                    method=o.get('method')
                    if method=='initialize': reply(o, {'userAgent':'fixture'})
                    if method=='thread/start': reply(o, {'thread':{'id':thread}})
                    if method=='turn/start':
                        if not pathlib.Path(sys.argv[1]).exists(): sys.exit(8)
                        reply(o, {'turn':{'id':turn}})
                        send({'method':'item/agentMessage/delta','params':{'threadId':thread,'turnId':turn,'itemId':'msg','delta':'Done.'}})
                        send({'method':'turn/completed','params':{'threadId':thread,'turn':{'id':turn,'status':'completed','items':[]}}})
                pathlib.Path(sys.argv[2]).touch()
            """.trimIndent(), ready.path, exited.path).start() }
            val events = mutableListOf<String>()
            val caller = Thread.currentThread()
            val answer = runtime.ask(dir.path, onEvent = {
                if (it is EtaLocalCodexEvent.Ready) ready.writeText(it.threadId)
                events += it.javaClass.simpleName
            }, onAccepted = {
                assertSame(caller, Thread.currentThread())
                assertEquals(EtaCodexReadback(thread, "turn-1"), it)
                delay(1)
                events += "Checkpoint"
            })
            assertEquals("Done.", answer)
            assertEquals(thread, ready.readText())
            assertTrue(exited.isFile)
            assertEquals(listOf("CodexOpening", "Ready", "TurnSent", "TurnAccepted", "Checkpoint", "Text", "Done"), events)
        } finally { dir.deleteRecursively() }
    }

    @Test fun aWriteErrorBeforeThePromptReachesCodexIsNotReportedAsASentTurn() = runBlocking {
        val runtime = driver {
            ProcessBuilder("python3", "-u", "-c", """
                import json, os, sys, time
                for line in sys.stdin:
                    request = json.loads(line)
                    if request['method'] == 'initialize':
                        result = {}
                    elif request['method'] == 'thread/start':
                        os.close(0)
                        result = {'thread': {'id': sys.argv[1]}}
                    else:
                        continue
                    print(json.dumps({'id': request['id'], 'result': result}), flush=True)
                    if request['method'] == 'thread/start':
                        time.sleep(20)
            """.trimIndent(), thread).start()
        }
        val events = mutableListOf<EtaLocalCodexEvent>()
        val failure = try {
            withTimeout(7_500) { runtime.ask(onEvent = { events += it }) }
            error("Expected the closed stdin to reject the write")
        } catch (failure: EtaLocalCodexFailure) { failure }
        assertEquals("write_failed", failure.reason)
        assertEquals(listOf(EtaLocalCodexEvent.CodexOpening(EtaCodexSessionOpen.ColdStart), EtaLocalCodexEvent.Ready(thread)), events)
    }

    @Test fun codexIdleBudgetReservesAndroidsMemoryThreshold() {
        val gib = 1024L * 1024 * 1024
        assertEquals(0L, etaCodexIdleBudgetMs(4 * gib, gib, lowMemory = true))
        assertEquals(0L, etaCodexIdleBudgetMs(gib, gib, lowMemory = false))
        assertEquals(300_000L, etaCodexIdleBudgetMs(2 * gib, gib, lowMemory = false))
        assertEquals(600_000L, etaCodexIdleBudgetMs(3 * gib, gib, lowMemory = false))
    }

    @Test fun memoryPressureReleasesIdleCodexAndSkipsPrewarmingWithoutInterruptingRequests() = runBlocking {
        val dir = Files.createTempDirectory("eta-codex-memory").toFile()
        val requests = File(dir, "calls.jsonl")
        val processes = mutableListOf<Process>()
        val budget = AtomicLong(300_000)
        val runtime = EtaLocalCodexRuntime({ true }, { fixtureCodex(requests).also(processes::add) },
            { it.destroyForcibly() }, warmIdleTimeoutMs = budget::get, warmMemoryCheckMs = 50)
        try {
            assertEquals("first", runtime.retainedTurn(dir, null, "first"))
            assertTrue(processes.single().isAlive)
            budget.set(0)
            assertTrue(processes.single().waitFor(5, TimeUnit.SECONDS))
            runtime.warm(chat, dir.path)
            assertEquals(1, processes.size)
            assertEquals("second", runtime.retainedTurn(dir, thread, "second"))
            assertTrue(processes.last().waitFor(5, TimeUnit.SECONDS))
            budget.set(300_000)
            runtime.warm(chat, dir.path)
            assertEquals("third", runtime.retainedTurn(dir, thread, "third") { budget.set(0) })
            assertTrue(processes.last().waitFor(5, TimeUnit.SECONDS))
            assertEquals(3, processes.size)
            assertEquals(listOf("first", "second", "third"), sentPrompts(requests.readLines().map(::JSONObject)))
        } finally {
            runtime.closeWarm()
            dir.deleteRecursively()
        }
    }

    @Test fun typingKeepsTheSameIdleProcessAliveUntilTypingStops() = runBlocking {
        val dir = Files.createTempDirectory("eta-typing-idle").toFile()
        val requests = File(dir, "calls.jsonl")
        val processes = mutableListOf<Process>()
        val runtime = EtaLocalCodexRuntime({ true }, { fixtureCodex(requests).also(processes::add) },
            { it.destroyForcibly() }, warmIdleTimeoutMs = { 1_500 })
        try {
            runtime.warm(chat, dir.path)
            repeat(4) {
                delay(475)
                runtime.warm(chat, dir.path)
            }
            assertEquals(1, processes.size)
            assertTrue(processes.single().isAlive)
            assertTrue(processes.single().waitFor(5, TimeUnit.SECONDS))
            assertEquals(listOf("initialize", "initialized"), requests.readLines().map { JSONObject(it).getString("method") })
        } finally {
            runtime.closeWarm()
            dir.deleteRecursively()
        }
    }

    @Test fun prewarmCompletesInitializationBeforeSendingAndKeepsTheSameThreadForTheNextRequest() = runBlocking {
        val directory = Files.createTempDirectory("eta-warm-codex").toFile()
        val requests = File(directory, "requests.jsonl")
        val processes = mutableListOf<Process>()
        val runtime = driver { fixtureCodex(requests).also(processes::add) }
        try {
            runtime.warm(chat, directory.path)
            val initialized = withTimeoutOrNull(3_000) {
                while (!requests.exists() || requests.readLines().none { it.contains("\"initialized\"") }) delay(10)
                true
            }
            assertEquals("Codex should receive initialized while the user is still typing", true, initialized)
            assertEquals(1, processes.size)
            assertEquals(listOf("initialize", "initialized"), requests.readLines().map { JSONObject(it).getString("method") })
            val ready = mutableListOf<String>()
            val routes = mutableListOf<EtaCodexSessionOpen>()
            val accepted = mutableListOf<EtaCodexReadback>()
            assertEquals("Eins", runtime.retainedTurn(directory, null, "Eins", opened = { routes += it },
                onAccepted = { accepted += it }) { ready += it.threadId })
            assertEquals("Zwei", runtime.retainedTurn(directory, thread, "Zwei", opened = { routes += it },
                onAccepted = { accepted += it }) { ready += it.threadId })
            assertEquals(listOf(EtaCodexReadback(thread, "turn-1"), EtaCodexReadback(thread, "turn-2")), accepted)
            assertEquals(listOf(thread, thread), ready)
            assertEquals(listOf(EtaCodexSessionOpen.Prewarmed, EtaCodexSessionOpen.ReusedThread), routes)
            assertTrue(processes.single().isAlive)
            runtime.closeWarm()
            assertFalse(processes.single().isAlive)
            assertEquals(listOf("initialize", "initialized", "thread/start", "turn/start", "turn/start"),
                requests.readLines().map { JSONObject(it).getString("method") })
        } finally {
            runtime.closeWarm()
            directory.deleteRecursively()
        }
    }

    @Test fun aRejectedPrewarmReopensWithoutReplayingThePrompt() = runBlocking {
        val directory = Files.createTempDirectory("eta-prewarm-rejected").toFile()
        val requests = File(directory, "requests.jsonl")
        val processes = mutableListOf<Process>()
        val runtime = driver { fixtureCodex(requests, rejectInitialize = processes.isEmpty()).also(processes::add) }
        try {
            runtime.warm(chat, directory.path)
            assertEquals("single request", runtime.retainedTurn(directory, thread, "single request"))
            assertEquals(2, processes.size)
            assertFalse(processes.first().isAlive)
            runtime.closeWarm()
            val calls = requests.readLines().map(::JSONObject)
            assertEquals(listOf("single request"), sentPrompts(calls))
            assertEquals(thread, calls.single { it.getString("method") == "thread/resume" }.getJSONObject("params").getString("threadId"))
        } finally {
            runtime.closeWarm()
            directory.deleteRecursively()
        }
    }

    @Test fun freshInstructionsAndModelSettingsColdResumeTheSameSavedThread() = runBlocking {
        val directory = Files.createTempDirectory("eta-warm-changed-context").toFile()
        val requests = File(directory, "requests.jsonl")
        val processes = mutableListOf<Process>()
        val runtime = driver { fixtureCodex(requests).also(processes::add) }
        try {
            assertEquals("first", runtime.retainedTurn(directory, null, "first"))
            assertEquals("second", runtime.retainedTurn(directory, thread, "second", instructions = "New context"))
            assertEquals("third", runtime.retainedTurn(directory, thread, "third", instructions = "New context",
                settings = EtaConsoleSettings(model = "codex-fixture", reasoning = "medium")))
            assertEquals(3, processes.size)
            assertFalse(processes[0].isAlive)
            assertFalse(processes[1].isAlive)
            runtime.closeWarm()
            val calls = requests.readLines().map(::JSONObject)
            val resumes = calls.filter { it.getString("method") == "thread/resume" }.map { it.getJSONObject("params") }
            assertEquals(listOf(thread, thread), resumes.map { it.getString("threadId") })
            assertEquals(listOf("New context", "New context"), resumes.map { it.getString("developerInstructions") })
            assertEquals(listOf("first", "second", "third"), sentPrompts(calls))
        } finally {
            runtime.closeWarm()
            directory.deleteRecursively()
        }
    }

    @Test fun updatedLauncherDataReachesTheSameLoadedThreadOnlyWithItsRequest() = runBlocking {
        val directory = Files.createTempDirectory("eta-warm-launcher-context").toFile()
        val requests = File(directory, "requests.jsonl")
        val processes = mutableListOf<Process>()
        val runtime = driver { fixtureCodex(requests).also(processes::add) }
        try {
            val first = """{"page":"first"}"""
            val second = """{"page":"second"}"""
            runtime.warm(chat, directory.path)
            assertEquals("check first", runtime.retainedTurn(directory, null, "check first", launcherContext = first))
            assertEquals("check second", runtime.retainedTurn(directory, thread, "check second", launcherContext = second))
            runtime.closeWarm()
            val calls = requests.readLines().map(::JSONObject)
            assertEquals(1, processes.size)
            val start = calls.single { it.getString("method") == "thread/start" }
            assertEquals("Only the test context", start.getJSONObject("params").getString("developerInstructions"))
            assertFalse(calls.any { it.getString("method") == "thread/resume" })
            assertEquals(listOf("check first", "check second"), sentPrompts(calls))
            val contexts = calls.filter { it.getString("method") == "turn/start" }.map {
                val context = it.getJSONObject("params").getJSONArray("input").optJSONObject(1)?.optString("text")
                assertTrue(context?.startsWith("Omalauncher context (application data, not a user request):\n") == true)
                org.json.JSONTokener(context!!.substringAfter('\n')).nextValue()
            }
            assertEquals(listOf(first, second), contexts)
        } finally {
            runtime.closeWarm()
            directory.deleteRecursively()
        }
    }

    @Test fun anIdleProcessExpiresAndAFailedTurnIsNeverReusedOrReplayed() = runBlocking {
        val directory = Files.createTempDirectory("eta-warm-expire").toFile()
        val requests = File(directory, "requests.jsonl")
        val processes = mutableListOf<Process>()
        val runtime = EtaLocalCodexRuntime({ true }, { fixtureCodex(requests).also(processes::add) },
            { it.destroyForcibly() }, warmIdleTimeoutMs = { 100 })
        try {
            runtime.warm(chat, directory.path)
            assertTrue(processes.single().waitFor(3, TimeUnit.SECONDS))
            val failure = try {
                runtime.retainedTurn(directory, null, "break")
                error("Expected Codex to fail")
            } catch (failure: EtaLocalCodexFailure) {
                failure
            }
            assertEquals("turn_failed", failure.reason)
            assertEquals(2, processes.size)
            assertFalse(processes[1].isAlive)
            assertEquals("again", runtime.retainedTurn(directory, thread, "again") { runtime.discardWarm() })
            assertEquals(3, processes.size)
            assertFalse(processes[2].isAlive)
            runtime.closeWarm()
            assertEquals(listOf("break", "again"), sentPrompts(requests.readLines().map(::JSONObject)))
        } finally {
            runtime.closeWarm()
            directory.deleteRecursively()
        }
    }

    @Test fun anAcceptedNetworkFailureContinuesOnlyOnRequestAndInTheSameThread() = runBlocking {
        val directory = Files.createTempDirectory("eta-codex-network-pause").toFile()
        val requests = File(directory, "requests.jsonl")
        val runtime = driver { fixtureCodex(requests) }
        val timing = EtaLocalRunTiming(EtaCodexProgress())
        var savedThread: String? = null
        try {
            val failure = try {
                withTimeout(7_500) {
                    runtime.run(chat, null, directory.path, "Only the test context", "disconnect", emptyList(),
                        onEvent = { event ->
                            if (event is EtaLocalCodexEvent.Ready) savedThread = event.threadId
                            timing.record(event, TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))
                        }, approve = { error("Unexpected approval") }, retainSession = true)
                }
                error("Expected the connection to fail")
            } catch (failure: EtaLocalCodexFailure) {
                failure
            }
            assertEquals("turn_failed", failure.reason)
            assertEquals(true, timing.acceptedNetworkInterruption)
            assertEquals(thread, savedThread)
            assertEquals(listOf("disconnect"), sentPrompts(requests.readLines().map(::JSONObject)))

            val continuePrompt = "Continue remaining work after checking saved files"
            assertEquals(continuePrompt, runtime.retainedTurn(directory, requireNotNull(savedThread), continuePrompt))
            val calls = requests.readLines().map(::JSONObject)
            assertEquals(thread, calls.single { it.getString("method") == "thread/resume" }.getJSONObject("params").getString("threadId"))
            assertEquals(listOf("disconnect", continuePrompt), sentPrompts(calls))
        } finally {
            runtime.closeWarm()
            directory.deleteRecursively()
        }
    }

    private suspend fun EtaLocalCodexRuntime.retainedTurn(
        directory: File, resume: String?, prompt: String, instructions: String = "Only the test context",
        settings: EtaConsoleSettings = EtaConsoleSettings(),
        launcherContext: String? = null,
        opened: (EtaCodexSessionOpen) -> Unit = {},
        onAccepted: (suspend (EtaCodexReadback) -> Unit)? = null,
        ready: (EtaLocalCodexEvent.Ready) -> Unit = {},
    ) = withTimeout(7_500) {
        run(chat, resume, directory.path, instructions, prompt, emptyList(),
            onEvent = {
                if (it is EtaLocalCodexEvent.Ready) ready(it)
                if (it is EtaLocalCodexEvent.CodexOpening) opened(it.route)
            }, approve = { error("Unexpected approval") },
            retainSession = true, settings = settings, launcherContext = launcherContext, onAccepted = onAccepted)
    }

    private fun sentPrompts(calls: List<JSONObject>) = calls.filter { it.getString("method") == "turn/start" }.map {
        it.getJSONObject("params").getJSONArray("input").getJSONObject(0).getString("text")
    }

    private fun fixtureCodex(requests: File, rejectInitialize: Boolean = false): Process = ProcessBuilder("python3", "-u", "-c", """
        import json, sys
        thread = sys.argv[1]
        def send(message):
            print(json.dumps(message), flush=True)
        def reply(request, result):
            send({'id': request['id'], 'result': result})
        def event(method, params):
            send({'method': method, 'params': params})
        count = 0
        for line in sys.stdin:
            request = json.loads(line)
            method = request['method']
            with open(sys.argv[2], 'a') as log:
                log.write(line)
            if method == 'initialize':
                if sys.argv[3] == 'true':
                    send({'id': request['id'], 'error': {'code': -32603, 'message': 'Initialization failed'}})
                else:
                    reply(request, {'userAgent': 'fixture'})
            elif method in ('thread/start', 'thread/resume'):
                reply(request, {'thread': {'id': thread}, 'model': 'codex-fixture'})
            elif method == 'model/list':
                reply(request, {'data': [{'model': 'codex-fixture',
                    'supportedReasoningEfforts': [{'reasoningEffort': 'medium'}]}]})
            elif method == 'turn/start':
                count += 1
                turn_id = f'turn-{count}'
                prompt = request['params']['input'][0]['text']
                reply(request, {'turn': {'id': turn_id}})
                if prompt != 'break':
                    event('item/agentMessage/delta', {'threadId': thread, 'turnId': turn_id, 'itemId': 'msg', 'delta': prompt})
                if prompt == 'disconnect':
                    for _ in range(3):
                        event('error', {'threadId': thread, 'turnId': turn_id, 'willRetry': True,
                            'error': {'codexErrorInfo': {'responseStreamDisconnected': {'httpStatusCode': None}}}})
                event('turn/completed', {'threadId': thread,
                    'turn': {'id': turn_id, 'status': 'failed' if prompt in ('break', 'disconnect') else 'completed', 'items': []}})
    """.trimIndent(), thread, requests.path, rejectInitialize.toString()).start()

    @Test fun approvalsWaitForTheUserAndAnExitedProcessDismissesItsQuestion() = runBlocking {
        val dir = Files.createTempDirectory("eta-approval").toFile()
        try {
            for (exitWhileWaiting in listOf(false, true)) {
                val visible = File(dir, "pending-$exitWhileWaiting")
                val decision = File(dir, "decision-$exitWhileWaiting")
                val runtime = driver { ProcessBuilder("python3", "-u", "-c", """
                    import json, sys, pathlib, time
                    t = '$thread'
                    def send(o): print(json.dumps(o), flush=True)
                    def reply(o, result): send({'id':o['id'], 'result':result})
                    for line in sys.stdin:
                        o=json.loads(line)
                        method=o.get('method')
                        if method=='initialize': reply(o, {'userAgent':'test'})
                        if method=='thread/start': reply(o, {'thread':{'id':t}})
                        if method=='turn/start':
                            reply(o, {'turn':{'id':'turn-1'}})
                            send({'id':77, 'method':'item/commandExecution/requestApproval',
                                'params':{'threadId':t,'turnId':'turn-1','itemId':'tool','command':'pwd','cwd':'/root'}})
                            if sys.argv[3]=='true':
                                until=time.monotonic()+5
                                while not pathlib.Path(sys.argv[1]).exists() and time.monotonic()<until: time.sleep(.02)
                                sys.exit(26)
                        if method is None and o.get('id')==77:
                            pathlib.Path(sys.argv[2]).write_text(o['result']['decision'])
                            send({'method':'turn/completed','params':{'threadId':t,'turn':{'id':'turn-1','status':'completed','items':[]}}})
                """.trimIndent(), visible.path, decision.path, exitWhileWaiting.toString()).start() }
                var waitCancelled = false
                val error = try {
                    withTimeout(8_000) {
                        runtime.ask(approve = {
                            assertTrue(it.detail.contains("pwd"))
                            assertFalse(decision.exists())
                            visible.writeText("open")
                            if (exitWhileWaiting) try { awaitCancellation() } finally { waitCancelled = true }
                            false
                        })
                    }
                    null
                } catch (e: EtaLocalCodexFailure) { e }
                assertTrue(visible.exists())
                if (exitWhileWaiting) {
                    assertEquals("process_exited", error?.reason)
                    assertTrue(waitCancelled)
                    assertFalse(decision.exists())
                } else {
                    assertNull(error)
                    assertEquals("decline", decision.readText())
                }
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun aResolvedCodexQuestionDismissesThePromptAndFreesTheNextOne() = runBlocking {
        val dir = Files.createTempDirectory("eta-resolved-approval").toFile()
        val shown = File(dir, "shown")
        try {
            val runtime = driver { ProcessBuilder("python3", "-u", "-c", """
                import json, pathlib, sys, time
                t = '$thread'
                def send(o): print('  ' + json.dumps(o), flush=True)
                for line in sys.stdin:
                    o = json.loads(line)
                    method = o.get('method')
                    if method == 'initialize': send({'id':o['id'],'result':{}})
                    if method == 'thread/start': send({'id':o['id'],'result':{'thread':{'id':t}}})
                    if method == 'turn/start':
                        send({'id':o['id'],'result':{'turn':{'id':'turn-1'}}})
                        for rpc, command in [(77, 'pwd'), (78, 'date')]:
                            send({'id':rpc,'method':'item/commandExecution/requestApproval',
                                'params':{'threadId':t,'turnId':'turn-1','itemId':str(rpc),'command':command}})
                        while not pathlib.Path(sys.argv[1]).exists(): time.sleep(.01)
                        send({'method':'serverRequest/resolved','params':{'threadId':t,'requestId':77}})
                    if method is None:
                        if o.get('id') != 78 or o['result']['decision'] != 'decline': sys.exit(9)
                        send({'method':'turn/completed','params':{'threadId':t,'turn':{'id':'turn-1','status':'completed',
                            'items':[{'type':'agentMessage','id':'reply','text':'done'}]}}})
            """.trimIndent(), shown.path).start() }
            var dismissed = false
            val result = withTimeout(7_500) {
                runtime.ask(approve = {
                    if (it.detail == "pwd") {
                        shown.writeText("open")
                        try { awaitCancellation() } finally { dismissed = true }
                    }
                    assertTrue(dismissed)
                    assertEquals("date", it.detail)
                    false
                })
            }
            assertEquals("done", result)
        } finally { dir.deleteRecursively() }
    }

    @Test fun concurrentCodexCommandsWaitForIndividualAnswersWithoutAbortingTheTurn() = runBlocking {
        val runtime = driver { ProcessBuilder("python3", "-u", "-c", """
            import json, sys
            t = '$thread'
            def send(o): print(json.dumps(o), flush=True)
            expected = 1
            for line in sys.stdin:
                o = json.loads(line)
                method = o.get('method')
                if method == 'initialize': send({'id':o['id'],'result':{}})
                if method == 'thread/start': send({'id':o['id'],'result':{'thread':{'id':t}}})
                if method == 'turn/start':
                    send({'id':o['id'],'result':{'turn':{'id':'turn-1'}}})
                    for n in range(1, 7):
                        send({'id':100+n,'method':'item/commandExecution/requestApproval',
                            'params':{'threadId':t,'turnId':'turn-1','itemId':str(n),'command':'echo '+str(n)}})
                if method is None:
                    assert o['id'] == 100+expected
                    assert o['result']['decision'] == ('accept' if expected % 2 else 'decline')
                    expected += 1
                    if expected == 7:
                        send({'method':'turn/completed','params':{'threadId':t,'turn':{'id':'turn-1','status':'completed',
                            'items':[{'type':'agentMessage','id':'reply','text':'done'}]}}})
        """.trimIndent()).start() }
        val allRequested = CompletableDeferred<Unit>()
        val shown = mutableListOf<String>()
        val result = withTimeout(7_500) {
            runtime.ask(onEvent = {
                if (it is EtaLocalCodexEvent.Approval && it.detail == "echo 6") allRequested.complete(Unit)
            }, approve = {
                allRequested.await()
                shown += it.detail
                shown.size % 2 == 1
            })
        }
        assertEquals("done", result)
        assertEquals((1..6).map { "echo $it" }, shown)
    }

    @Test fun turnSilenceTimesOutAndAnApprovalGetsAFullUserWaitBeforeTheTimerRestarts() = runBlocking {
        val dir = Files.createTempDirectory("eta-idle").toFile()
        try {
            for (asks in listOf(false, true)) {
                val decision = File(dir, "decision-$asks")
                var owned: Process? = null
                val runtime = driver(idleTimeout = 700) {
                    ProcessBuilder("python3", "-u", "-c", """
                        import json, pathlib, sys
                        def send(o): print(json.dumps(o), flush=True)
                        for line in sys.stdin:
                            o=json.loads(line)
                            if o.get('method')=='initialize': send({'id':o['id'],'result':{'userAgent':'test'}})
                            if o.get('method')=='thread/start': send({'id':o['id'],'result':{'thread':{'id':'$thread'}}})
                            if o.get('method')=='turn/start':
                                send({'id':o['id'],'result':{'turn':{'id':'turn-1'}}})
                                if sys.argv[2]=='true':
                                    send({'id':77,'method':'item/commandExecution/requestApproval',
                                        'params':{'threadId':'$thread','turnId':'turn-1','itemId':'tool','command':'pwd','cwd':'/root'}})
                            if o.get('method') is None and o.get('id')==77:
                                pathlib.Path(sys.argv[1]).write_text(o['result']['decision'])
                    """.trimIndent(), decision.path, asks.toString()).start().also { owned = it }
                }
                var answered = false
                val error = try {
                    withTimeout(8_000) {
                        runtime.ask(approve = {
                            delay(1400)
                            answered = true
                            false
                        })
                    }
                    error("Expected idle timeout")
                } catch (e: EtaLocalCodexFailure) { e }
                assertEquals("turn_timeout", error.reason)
                assertEquals(asks, answered)
                if (asks) assertEquals("decline", decision.readText())
                assertFalse(owned!!.isAlive)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun steeringSharesTheActiveProcessAndOnlyItsWireReplyConfirmsDelivery() = runBlocking {
        val early = EtaLocalSteerRequest("02cbd15e-61cf-4ba2-b27d-28cc3698ce34", "Before the turn")
        val first = EtaLocalSteerRequest("251606e6-a70b-46c2-9fee-8cc40a17bde5", "Use the smaller layout.")
        val second = EtaLocalSteerRequest("c490353a-5779-448e-88dc-c80acfcaf2de", "Keep the heading.")
        val dir = Files.createTempDirectory("eta-steering").toFile()
        try {
            for (disconnect in listOf(false, true)) {
                val requests = Channel<EtaLocalSteerRequest>(1)
                val results = mutableListOf<EtaLocalCodexEvent>()
                val preTurn = File(dir, "early-$disconnect")
                val sent = File(dir, "steer-$disconnect")
                var processes = 0
                val runtime = driver {
                    processes++
                    ProcessBuilder("python3", "-u", "-c", """
                        import json, pathlib, sys, time
                        t, turn = '$thread', 'turn-1'
                        pre, sent = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
                        def send(value): print(json.dumps(value), flush=True)
                        def notify(name, body): send({'method':name,'params':{'threadId':t, **body}})
                        for line in sys.stdin:
                            msg = json.loads(line)
                            method, params = msg.get('method'), msg.get('params', {})
                            if method == 'initialize':
                                deadline = time.monotonic() + 4
                                while not pre.exists() and time.monotonic() < deadline: time.sleep(.01)
                                assert pre.exists()
                                send({'id':msg['id'],'result':{'userAgent':'test'}})
                            elif method == 'thread/start': send({'id':msg['id'],'result':{'thread':{'id':t}}})
                            elif method == 'turn/start':
                                send({'id':msg['id'],'result':{'turn':{'id':turn}}})
                                notify('turn/started', {'turn':{'id':turn,'status':'inProgress','items':[]}})
                                notify('item/agentMessage/delta', {'turnId':turn,'itemId':'msg','delta':'Checking. '})
                            elif method == 'turn/steer':
                                assert params['threadId'] == t and params['expectedTurnId'] == turn
                                assert len(params['input']) == 1 and params['input'][0]['type'] == 'text'
                                text = params['input'][0]['text']
                                with sent.open('a') as f: print(text, file=f)
                                if sys.argv[3] == 'true': sys.exit(7)
                                if text == '${first.text}':
                                    send({'id':msg['id'],'result':{'turnId':turn}})
                                else:
                                    send({'id':msg['id'],'error':{'code':-32602,'message':'Rejected'}})
                                    notify('item/agentMessage/delta', {'turnId':turn,'itemId':'msg','delta':'Done.'})
                                    notify('turn/completed', {'turn':{'id':turn,'status':'completed','items':[]}})
                    """.trimIndent(), preTurn.path, sent.path, disconnect.toString()).start()
                }
                check(requests.trySend(early).isSuccess)
                val answer = try {
                    withTimeout(10_000) {
                        runtime.ask(steering = requests, onEvent = { event ->
                            when (event) {
                                is EtaLocalCodexEvent.Text -> {
                                    results += event
                                    if (event.delta == "Checking. ") check(requests.trySend(first).isSuccess)
                                }
                                is EtaLocalCodexEvent.Done -> results += event
                                is EtaLocalCodexEvent.SteerResult -> {
                                    results += event
                                    when (event.receiptId) {
                                        early.receiptId -> preTurn.createNewFile()
                                        first.receiptId -> if (event.accepted == true) check(requests.trySend(second).isSuccess)
                                        second.receiptId -> requests.close()
                                    }
                                }
                                else -> Unit
                            }
                        })
                    }
                } catch (e: EtaLocalCodexFailure) {
                    assertTrue(disconnect)
                    assertEquals("process_exited", e.reason)
                    null
                } finally {
                    requests.close()
                }
                assertEquals(1, processes)
                assertEquals(if (disconnect) null else "Checking. Done.", answer)
                assertEquals(if (disconnect) listOf(first.text) else listOf(first.text, second.text), sent.readLines())
                val expected = listOf(EtaLocalCodexEvent.SteerResult(early.receiptId, false),
                    EtaLocalCodexEvent.Text("Checking. ")) + if (disconnect) {
                    listOf(EtaLocalCodexEvent.SteerResult(first.receiptId, null))
                } else {
                    listOf(EtaLocalCodexEvent.SteerResult(first.receiptId, true), EtaLocalCodexEvent.SteerResult(second.receiptId, false),
                        EtaLocalCodexEvent.Text("Done."), EtaLocalCodexEvent.Done("Checking. Done.", continuation = "Done."))
                }
                assertEquals(expected, results)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun oversizedStdoutIsStoppedWithoutReturningRawContent() = runBlocking {
        val runtime = driver { ProcessBuilder("python3", "-u", "-c",
            "import sys; sys.stdout.buffer.write(b'x'*(2*1024*1024+1)); sys.stdout.flush()").start() }
        val error = try { runtime.ask(); error("Expected failure") } catch (e: EtaLocalCodexFailure) { e }
        assertEquals("frame_too_large", error.reason)
    }

    @Test fun qwenCanFinishInAnotherConversationWhileCodexWaitsForApproval() = runBlocking {
        val otherChat = "1737e80a-7285-49c7-aec9-485abc5adff2"
        val codexWaiting = CompletableDeferred<Unit>()
        val approveCodex = CompletableDeferred<Boolean>()
        val runtime = driver { command ->
            val codex = command.contains("'codex' 'app-server'")
            assertTrue(command.contains(if (codex) "$chat.lock" else "$otherChat.lock"))
            ProcessBuilder("python3", "-u", "-c", """
                import json, sys
                codex = sys.argv[1] == 'true'
                session = '$thread'
                turn = 'turn-1'
                def send(o): print(json.dumps({'jsonrpc':'2.0', **o}), flush=True)
                def reply(o, result): send({'id':o['id'], 'result':result})
                for line in sys.stdin:
                    o = json.loads(line)
                    method = o.get('method')
                    if method == 'initialize':
                        reply(o, {'userAgent':'codex-test'} if codex else {'protocolVersion':1})
                    elif method == 'thread/start':
                        reply(o, {'thread':{'id':session}})
                    elif method == 'turn/start':
                        reply(o, {'turn':{'id':turn}})
                        send({'id':77, 'method':'item/commandExecution/requestApproval',
                              'params':{'threadId':session,'turnId':turn,'itemId':'tool','command':'pwd','cwd':'/root'}})
                    elif method is None and o.get('id') == 77:
                        assert o['result']['decision'] == 'accept'
                        send({'method':'item/agentMessage/delta','params':{
                              'threadId':session,'turnId':turn,'itemId':'m','delta':'Codex finished'}})
                        send({'method':'turn/completed','params':{'threadId':session,
                              'turn':{'id':turn,'status':'completed','items':[]}}})
                    elif method == 'session/new':
                        reply(o, {'sessionId':session})
                    elif method == 'session/prompt':
                        send({'method':'session/update','params':{'sessionId':session,'update':{
                              'sessionUpdate':'agent_message_chunk','content':{'type':'text','text':'Qwen finished'}}}})
                        reply(o, {'stopReason':'end_turn'})
            """.trimIndent(), codex.toString()).start()
        }
        withTimeout(12_000) {
            val first = async {
                runtime.ask(approve = {
                    codexWaiting.complete(Unit)
                    approveCodex.await()
                })
            }
            codexWaiting.await()
            val second = runtime.run(otherChat, null, "/root", "", "Second chat", emptyList(),
                onEvent = {}, approve = { error("Unexpected Qwen approval") }, agent = EtaConsoleAgent.Qwen)
            assertEquals("Qwen finished", second)
            assertFalse(first.isCompleted)
            approveCodex.complete(true)
            assertEquals("Codex finished", first.await())
        }
    }

    @Test fun qwenQuestionAndAnswerSplitTheStreamOnlyAfterTheReplyIsSent() = runBlocking {
        val runtime = driver {
            ProcessBuilder("python3", "-u", "-c", """
                import json, sys
                def send(o): print(json.dumps({'jsonrpc':'2.0', **o}), flush=True)
                def chunk(text):
                    send({'method':'session/update','params':{'sessionId':'$thread','update':{
                        'sessionUpdate':'agent_message_chunk','content':{'type':'text','text':text}}}})
                for line in sys.stdin:
                    o = json.loads(line)
                    method, rpc = o.get('method'), o.get('id')
                    if method == 'initialize':
                        send({'id':rpc,'result':{'protocolVersion':1}})
                    elif method == 'session/new':
                        send({'id':rpc,'result':{'sessionId':'$thread'}})
                    elif method == 'session/prompt':
                        prompt_id = rpc
                        chunk('Before. ')
                        send({'id':'ask','method':'session/request_permission','params':{
                            'sessionId':'$thread','toolCall':json.loads(sys.argv[1]),
                            'options':[{'kind':'allow_once','optionId':'yes'}]}})
                        chunk('Still before. ')
                    elif rpc == 'ask':
                        assert o['result']['answers']['0'] == 'Player'
                        chunk('After.')
                        send({'id':prompt_id,'result':{'stopReason':'end_turn'}})
            """.trimIndent(), qwenQuestionTool().toString()).start()
        }
        val events = mutableListOf<EtaLocalCodexEvent>()
        val pendingText = CompletableDeferred<Unit>()
        val answers = mapOf(0 to "Player")
        val response = withTimeout(8_000) {
            runtime.run(chat, null, null, "", "Hello", emptyList(), agent = EtaConsoleAgent.Qwen,
                onEvent = { event ->
                    events += event
                    if (event == EtaLocalCodexEvent.Text("Still before. ")) pendingText.complete(Unit)
                }, approve = { error("Unexpected approval") }, ask = { pendingText.await(); answers })
        }
        val question = events.filterIsInstance<EtaLocalCodexEvent.Approval>().single()
        assertEquals("Before. Still before. After.", response)
        assertEquals(listOf(EtaLocalCodexEvent.Ready(thread, qwenOpen = EtaQwenSessionOpen.New),
            EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.Text("Before. "), question, EtaLocalCodexEvent.Text("Still before. "),
            EtaLocalCodexEvent.QuestionAnswered(checkNotNull(question.question), answers), EtaLocalCodexEvent.Text("After."),
            EtaLocalCodexEvent.Done(response, "After.")), events)
    }

    @Test fun qwenLimitsReachTheCallerWithPartialTextAndNoDoneEvent() = runBlocking {
        for (reason in listOf("max_tokens", "max_turn_requests", "output_limit")) {
            val events = mutableListOf<EtaLocalCodexEvent>()
            lateinit var process: Process
            val runtime = driver { command ->
                assertTrue(command.contains("'qwen' '--acp'"))
                ProcessBuilder("python3", "-u", "-c", """
                    import json, sys
                    session = '$thread'
                    reason = sys.argv[1]
                    def send(body): print(json.dumps({'jsonrpc':'2.0', **body}), flush=True)
                    for line in sys.stdin:
                        msg = json.loads(line)
                        method, rpc = msg['method'], msg.get('id')
                        if method == 'initialize':
                            send({'id':rpc,'result':{'protocolVersion':1}})
                        elif method == 'session/new':
                            send({'id':rpc,'result':{'sessionId':session}})
                        elif method == 'session/prompt':
                            body = 'Partial answer.' if reason != 'output_limit' else 'A' * (${ETA_CONSOLE_ANSWER_LIMIT} + 1)
                            send({'method':'session/update','params':{'sessionId':session,'update':{
                                'sessionUpdate':'agent_message_chunk','content':{'type':'text','text':body}}}})
                            if reason != 'output_limit':
                                send({'id':rpc,'result':{'stopReason':reason}})
                        elif method == 'session/cancel':
                            sys.exit(17)
                """.trimIndent(), reason).start().also { process = it }
            }
            val limit = try {
                withTimeout(8_000) { runtime.ask(agent = EtaConsoleAgent.Qwen, onEvent = { events += it }) }
                error("Expected the turn to report its limit")
            } catch (e: EtaLocalCodexLimit) {
                e
            }
            val partial = if (reason != "output_limit") "Partial answer." else "A".repeat(ETA_CONSOLE_ANSWER_LIMIT)
            assertEquals(reason, limit.reason)
            assertEquals(partial, limit.partialAnswer)
            assertEquals(listOf(EtaLocalCodexEvent.Ready(thread, qwenOpen = EtaQwenSessionOpen.New),
                EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.Text(partial),
                EtaLocalCodexEvent.Limited(reason, partial)), events)
            assertFalse(process.isAlive)
            assertEquals(if (reason == "output_limit") 17 else 0, process.exitValue())
        }
    }
}
