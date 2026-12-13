package dev.omalauncher.eta

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EtaAccessRuntimeTest {
    private val chat = "1737e80a-7285-49c7-aec9-485abc5adff1"
    private val thread = "55555555-2222-4333-8444-555555555555"

    private suspend fun EtaLocalCodexRuntime.send(
        mode: EtaAccessMode,
        agent: EtaConsoleAgent = EtaConsoleAgent.Codex,
        workshop: Boolean = false,
        visual: Boolean = false,
        started: suspend (EtaConsoleLaunch) -> Unit = {},
    ) = run(chat, thread.takeUnless { agent == EtaConsoleAgent.OpenCode }, "/root", "test", "hello", emptyList(),
        onEvent = {}, approve = { error("unexpected approval") }, accessMode = mode, agent = agent,
        workshopOnly = workshop, visualOnly = visual, retainSession = true, onLaunch = started)

    @Test fun noRootFallbackOrSpeculativeLaunch() = runBlocking {
        var roots = 0
        val runtime = EtaLocalCodexRuntime({ true }, { error("unexpected PRoot") }, { error("unexpected stop") },
            startRoot = { roots++; throw IOException("denied") })
        for (agent in EtaConsoleAgent.entries) {
            for (mode in EtaAccessMode.entries) {
                if (mode != EtaAccessMode.Default || agent == EtaConsoleAgent.OpenCode) {
                    runtime.warm(chat, null, agent = agent, accessMode = mode)
                }
            }
        }
        assertEquals(0, roots)
        val result = runCatching { runtime.send(EtaAccessMode.Android) }
        assertEquals("root_unavailable", (result.exceptionOrNull() as EtaLocalCodexFailure).reason)
        assertEquals(1, roots)
    }

    @Test fun workshopAndQuickReviewsNeverSpawnPrivilegedProcesses() = runBlocking {
        val commands = mutableListOf<String>()
        val runtime = EtaLocalCodexRuntime({ true }, { commands += it; throw IOException("fixture") },
            { error("unexpected stop") }, startRoot = { error("unexpected root") })
        for (agent in EtaConsoleAgent.entries) {
            val result = runCatching { runtime.send(EtaAccessMode.Android, agent, workshop = true) }
            val reason = if (agent == EtaConsoleAgent.OpenCode) "permission_unavailable" else "launch_failed"
            assertEquals(reason, (result.exceptionOrNull() as EtaLocalCodexFailure).reason)
        }
        val quick = runCatching { runtime.send(EtaAccessMode.Android, EtaConsoleAgent.Qwen, visual = true) }
        assertEquals("launch_failed", (quick.exceptionOrNull() as EtaLocalCodexFailure).reason)
        assertEquals(3, commands.size)
        assertEquals(2, commands.count { "__omalauncher_visual_no_tools__" in it })
    }

    @Test fun cancellationInterruptsOutstandingRootRequest() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val interrupted = AtomicBoolean(false)
        val runtime = EtaLocalCodexRuntime({ true }, { error("unexpected PRoot") }, { error("unexpected stop") },
            startRoot = {
                started.complete(Unit)
                try {
                    CountDownLatch(1).await(3, TimeUnit.SECONDS)
                    error("unexpected start")
                } finally {
                    interrupted.set(true)
                }
            })
        withTimeout(5_000) {
            val job = launch { runtime.send(EtaAccessMode.Android) }
            started.await()
            job.cancelAndJoin()
        }
        assertTrue(interrupted.get())
    }

    @Test fun cancellationClosesPrivilegedProcessEvenWhenItIgnoresStdin() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val process = ProcessBuilder("sleep", "20").start()
        val revoked = AtomicBoolean(false)
        val supervised = object : Process() {
            override fun getInputStream() = process.inputStream
            override fun getOutputStream() = process.outputStream
            override fun getErrorStream() = process.errorStream
            override fun exitValue() = process.exitValue()
            override fun waitFor() = process.waitFor()
            override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
                assertTrue("Revoke the root lease before waiting for the CLI to exit", revoked.get())
                return process.waitFor(timeout, unit)
            }
            override fun destroy() {
                revoked.set(true)
                process.destroy()
            }
        }
        val runtime = EtaLocalCodexRuntime({ true }, { error("unexpected PRoot") }, { error("wrong stop") },
            startRoot = { supervised })
        try {
            withTimeout(6_000) {
                val job = launch { runtime.send(EtaAccessMode.Android, started = { started.complete(Unit) }) }
                started.await()
                job.cancelAndJoin()
            }
            assertTrue(revoked.get())
            assertFalse(process.isAlive)
        } finally {
            process.destroyForcibly()
        }
    }

    private fun server() = ProcessBuilder("python3", "-u", "-c", """
        import json, sys
        thread = sys.argv[1]
        for line in sys.stdin:
            msg = json.loads(line)
            method = msg['method']
            if method == 'initialize':
                result = {}
            elif method in ('thread/start', 'thread/resume'):
                if msg['params'].get('sandbox') == 'danger-full-access':
                    assert method == 'thread/resume' and msg['params']['threadId'] == thread
                else:
                    assert method == 'thread/start' and msg['params']['ephemeral'] is True
                result = {'thread':{'id':thread}, 'approvalPolicy':'never', 'sandbox':{'type':'dangerFullAccess'}}
            elif method == 'turn/start':
                print(json.dumps({'id':msg['id'],'result':{'turn':{'id':'one'}}}))
                params = {'threadId':thread,'turnId':'one','itemId':'reply','delta':'done'}
                print(json.dumps({'method':'item/agentMessage/delta','params':params}))
                complete = {'threadId':thread,'turn':{'id':'one','status':'completed','items':[]}}
                print(json.dumps({'method':'turn/completed','params':complete}))
                continue
            else:
                continue
            print(json.dumps({'id':msg['id'],'result':result}))
    """.trimIndent(), thread).start()

    @Test fun rootTurnsKeepConversationButNeverBorrowOrRetainAProcess() = runBlocking {
        val ordinary = mutableListOf<Process>()
        val privileged = mutableListOf<Process>()
        val runtime = EtaLocalCodexRuntime({ true }, { server().also(ordinary::add) }, { it.destroyForcibly() },
            startRoot = { server().also(privileged::add) })
        try {
            withTimeout(8_000) {
                runtime.warm(chat, null)
                repeat(2) {
                    assertEquals("done", runtime.send(EtaAccessMode.Android, started = {
                        assertFalse(it.warm)
                        assertEquals(EtaConsoleEnvironment.Chroot, it.environment)
                    }))
                    assertFalse(ordinary.single().isAlive)
                    assertTrue(privileged.none { it.isAlive })
                }
                assertEquals(2, privileged.size)
                assertEquals("done", runtime.send(EtaAccessMode.Arch, started = {
                    assertEquals(EtaConsoleEnvironment.Proot, it.environment)
                }))
                assertEquals(2, ordinary.size)
                assertFalse(ordinary.last().isAlive)
            }
        } finally {
            runtime.closeWarm()
            (ordinary + privileged).forEach { if (it.isAlive) it.destroyForcibly() }
        }
    }

    @Test fun readOnlyCodexRefusesAnOverprivilegedServerBeforeSendingThePrompt() = runBlocking {
        val runtime = EtaLocalCodexRuntime({ true }, { command ->
            assertTrue("features.shell_tool=false" in command)
            assertTrue("features.hooks=false" in command)
            server()
        }, { it.destroyForcibly() }, startRoot = { error("unexpected root") })
        val result = runCatching { withTimeout(6_000) { runtime.send(EtaAccessMode.ReadOnly) } }
        assertEquals("permission_unavailable", (result.exceptionOrNull() as EtaLocalCodexFailure).reason)
        val args = etaConsoleArguments(EtaConsoleAgent.Qwen, false, EtaAccessMode.ReadOnly)
        assertTrue("--core-tools=__omalauncher_visual_no_tools__" in args)
        assertTrue("--allowed-mcp-server-names=__omalauncher_visual_no_servers__" in args)
    }
}
