package dev.omalauncher.eta

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaConsoleLifecycleTest {
    private val chat = "1737e80a-7285-49c7-aec9-485abc5adff1"
    private val thread = "55555555-2222-4333-8444-555555555555"

    private class Session(val dir: File, val mode: String) {
        val log = File(dir, "calls.jsonl")
        val calls get() = if (log.exists()) log.readLines().map(::JSONObject) else emptyList()
        val methods get() = calls.map { it.getString("method") }
        val events = mutableListOf<EtaLocalCodexEvent>()
        val launches = mutableListOf<EtaConsoleLaunch>()
        val processes = mutableListOf<Process>()
    }

    private fun exercise(mode: String, startup: Long = 2_500, idle: Long = 550,
        check: suspend Session.(EtaLocalCodexRuntime) -> Unit) = runBlocking {
        val test = Session(Files.createTempDirectory("eta-console").toFile(), mode)
        val runtime = EtaLocalCodexRuntime({ true }, { test.server() }, { it.destroyForcibly() }, startup, idle)
        try {
            withTimeout(10_000) { test.check(runtime) }
        } finally {
            runtime.closeWarm()
            test.processes.forEach { if (it.isAlive) it.destroyForcibly() }
            test.dir.deleteRecursively()
        }
    }

    private suspend fun Session.ask(runtime: EtaLocalCodexRuntime, qwen: Boolean = false, resume: String? = null,
        instructions: String = "current context", model: String? = null, folder: String = dir.path) =
        runtime.run(chat, resume, folder, instructions, "test", emptyList(), model = model,
            onLaunch = { launches += it }, onEvent = { events += it }, approve = { false }, retainSession = true,
            agent = if (qwen) EtaConsoleAgent.Qwen else EtaConsoleAgent.Codex)

    @Test fun unrelatedTrafficDoesNotKeepAStalledTurnAliveAndRecoveryNeverReplaysTheRequest() = exercise("noise") { runtime ->
        assertEquals("recovered", ask(runtime))
        assertEquals(1, methods.count { it == "turn/start" })
        assertEquals(1, methods.count { it == "thread/turns/list" })
        assertEquals(EtaCodexFailureCode.TurnTimeout, events.filterIsInstance<EtaLocalCodexEvent.CheckingReply>().single().cause)
    }

    @Test fun realReasoningActivitySurvivesLongerThanTheIdleLimit() = exercise("progress") { runtime ->
        assertEquals("done", ask(runtime))
        assertEquals(1, processes.size)
    }

    @Test fun preparingAModelCannotConsumeTheLongerTurnDeadline() = exercise("model", startup = 700, idle = 2_000) { runtime ->
        val failure = runCatching { ask(runtime, model = "unknown-model") }.exceptionOrNull()
        assertEquals("startup_timeout", (failure as? EtaLocalCodexFailure)?.reason)
        assertTrue("model/list" in methods)
        assertFalse("turn/start" in methods)
    }

    @Test fun hungPrewarmLeavesTimeForOneColdStartWithoutDoublingTheStartupBudget() =
        exercise("blocked", startup = 1_600) { runtime ->
            runtime.warm(chat, dir.path)
            val then = System.nanoTime()
            val failure = runCatching { ask(runtime) }.exceptionOrNull()
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - then)
            assertEquals("startup_timeout", (failure as? EtaLocalCodexFailure)?.reason)
            assertEquals(2, processes.size)
            assertTrue("startup took $elapsed ms", elapsed < 2_600L)
            assertFalse("turn/start" in methods)
        }

    @Test fun healthyFallbackAfterStalledPrewarmOnlySendsOnce() = exercise("fallback", startup = 1_600) { runtime ->
        runtime.warm(chat, dir.path)
        assertEquals("done", ask(runtime))
        assertTrue(launches.single().fallback)
        assertEquals(2, processes.size)
        assertEquals(1, methods.count { it == "turn/start" })
    }

    @Test fun qwenKeepsOneProcessForTheSameThreadAndRefreshesContextWithoutReplayingHistory() =
        exercise("qwen") { runtime ->
            assertEquals("one", ask(runtime, qwen = true))
            assertEquals("two", ask(runtime, qwen = true, resume = thread, instructions = "new context"))
            assertEquals(1, processes.size)
            assertEquals(listOf("initialize", "session/new", "session/prompt", "session/prompt"), methods)
            assertTrue(calls.last().toString().contains("new context"))
            assertFalse(calls.last().toString().contains("current context"))
            assertEquals("one", ask(runtime, qwen = true, resume = thread, folder = "/root"))
            assertEquals(2, processes.size)
            assertFalse(processes.first().isAlive)
            assertTrue("session/load" in methods)
        }

    @Test fun qwenPreparesOnlyTheProtocolAndReusesItWithoutPromptingDuringTyping() =
        exercise("qwen") { runtime ->
            runtime.warm(chat, dir.path, agent = EtaConsoleAgent.Qwen)
            assertEquals("one", ask(runtime, qwen = true))
            assertTrue(launches.single().warm)
            assertEquals(listOf("initialize", "session/new", "session/prompt"), methods)
            assertEquals(1, events.count { it == EtaLocalCodexEvent.TurnSent })
        }

    @Test fun qwenIgnoresTrafficFromOtherSessionsWhileWaitingForThisTask() =
        exercise("qwen-noise") { runtime ->
            val failure = runCatching { ask(runtime, qwen = true) }.exceptionOrNull()
            assertEquals("turn_timeout", (failure as? EtaLocalCodexFailure)?.reason)
            assertEquals(1, methods.count { it == "session/prompt" })
            assertTrue(events.none { it is EtaLocalCodexEvent.Text })
        }

    @Test fun qwenReasoningKeepsTheTurnAliveWithoutSendingThoughtsToTheChat() =
        exercise("qwen-progress") { runtime ->
            assertEquals("one", ask(runtime, qwen = true))
            assertEquals(1, events.count { it == EtaLocalCodexEvent.ModelActivity })
            assertEquals(listOf("one"), events.filterIsInstance<EtaLocalCodexEvent.Text>().map { it.delta })
        }

    private fun Session.server() = ProcessBuilder("python3", "-u", "-c", """
        import json, sys, time
        path, thread, mode, index = sys.argv[1:]
        def send(value): print(json.dumps(value), flush=True)
        def reply(result): send({'jsonrpc':'2.0','id':req['id'],'result':result})
        def emit(method, **params):
            send({'method':method,'params':dict(params, threadId=thread, turnId='current')})
        turns=0
        for line in sys.stdin:
            req=json.loads(line)
            method=req['method']
            with open(path,'a') as log: log.write(line)
            if mode=='blocked' or (mode=='fallback' and index=='0'): continue
            if method=='initialize':
                reply({'protocolVersion':1,'agentCapabilities':{'loadSession':True}} if mode.startswith('qwen') else {})
            elif method in ('session/new','session/load'):
                reply({'sessionId':thread})
            elif method=='session/prompt':
                turns+=1
                if mode in ('qwen-noise','qwen-progress'):
                    for i in range(25):
                        time.sleep(0.05)
                        send({'jsonrpc':'2.0','method':'session/update','params':{
                            'sessionId':'other' if mode=='qwen-noise' else thread,
                            'update':{'sessionUpdate':'agent_thought_chunk','content':{'type':'text','text':'hidden'}}}})

                content={'type':'text','text':'one' if turns==1 else 'two'}
                send({'jsonrpc':'2.0','method':'session/update','params':{'sessionId':thread,
                    'update':{'sessionUpdate':'agent_message_chunk','content':content}}})
                reply({'stopReason':'end_turn'})
            elif method=='thread/start': reply({'thread':{'id':thread}})
            elif method=='turn/start':
                reply({'turn':{'id':'current'}})
                if mode in ('noise','progress'):
                    for i in range(25):
                        time.sleep(0.05)
                        if mode=='noise': send({'method':'account/rateLimits/updated','params':{}})
                        else: emit('item/reasoning/summaryTextDelta',itemId='work',delta='a',summaryIndex=0)
                emit('item/agentMessage/delta',itemId='msg',delta='done')
                emit('turn/completed',turn={'id':'current','status':'completed','items':[]})
            elif method=='thread/turns/list':
                item={'type':'agentMessage','phase':'final_answer','text':'recovered'}
                reply({'data':[{'id':'current','status':'completed','itemsView':'full','items':[item]}]})
    """.trimIndent(), log.path, thread, mode, processes.size.toString()).start().also(processes::add)
}
