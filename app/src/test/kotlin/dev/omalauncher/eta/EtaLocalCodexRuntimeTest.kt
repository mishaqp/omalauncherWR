package dev.omalauncher.eta

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
        onEvent: suspend (EtaLocalCodexEvent) -> Unit = {},
        approve: suspend (EtaLocalCodexEvent.Approval) -> Boolean = { fail("Unexpected approval"); false },
    ) = run(chat, null, cwd, "Help with this project.", "Hello", emptyList(), onEvent = onEvent, approve = approve, agent = agent)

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
            val answer = runtime.ask(dir.path, onEvent = { if (it is EtaLocalCodexEvent.Ready) ready.writeText(it.threadId) })
            assertEquals("Done.", answer)
            assertEquals(thread, ready.readText())
            assertTrue(exited.isFile)
        } finally { dir.deleteRecursively() }
    }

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

    @Test fun oversizedStdoutIsStoppedWithoutReturningRawContent() = runBlocking {
        val runtime = driver { ProcessBuilder("python3", "-u", "-c",
            "import sys; sys.stdout.buffer.write(b'x'*(2*1024*1024+1)); sys.stdout.flush()").start() }
        val error = try { runtime.ask(); error("Expected failure") } catch (e: EtaLocalCodexFailure) { e }
        assertEquals("frame_too_large", error.reason)
    }
}
