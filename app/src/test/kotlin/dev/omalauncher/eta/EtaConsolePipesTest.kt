package dev.omalauncher.eta

import java.io.FilterInputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EtaConsolePipesTest {
    private suspend fun withPipes(script: String, readLimit: Int = Int.MAX_VALUE, check: suspend (ConsolePipes) -> Unit) {
        val process = ProcessBuilder("python3", "-u", "-c", script.trimIndent()).start()
        val pipes = ConsolePipes(object : Process() {
            private val stdout = object : FilterInputStream(process.inputStream) {
                override fun available() = 0
                override fun read(bytes: ByteArray, offset: Int, length: Int) = super.read(bytes, offset, minOf(readLimit, length))
            }
            override fun getInputStream() = stdout
            override fun getErrorStream() = process.errorStream
            override fun getOutputStream() = process.outputStream
            override fun waitFor() = process.waitFor()
            override fun waitFor(timeout: Long, unit: TimeUnit) = process.waitFor(timeout, unit)
            override fun exitValue() = process.exitValue()
            override fun destroy() = process.destroy()
            override fun destroyForcibly(): Process = process.destroyForcibly()
        })
        try {
            withTimeout(5_000) { check(pipes) }
        } finally {
            pipes.close { it.destroyForcibly() }
            assertFalse(process.isAlive)
        }
    }

    @Test fun idleReaderReceivesSplitUtf8AndPreservesFlushAcknowledgement() = runBlocking {
        withPipes("""
            import sys
            print('ready')
            data = sys.stdin.buffer.readline()
            sys.stdout.buffer.write(data[:1])
            sys.stdout.buffer.write(data[1:].rstrip() + b'\r\n\n')
            sys.stdin.readline()
        """, readLimit = 1) { pipes ->
            assertEquals("ready", (pipes.incoming.receive() as ConsoleInput.Line).text)
            assertTrue(pipes.canReuse)
            pipes.writeTurn(80, "🦉 Привет")
            val events = List(2) { pipes.incoming.receive() }
            assertEquals(80, events.filterIsInstance<ConsoleInput.TurnWritten>().single().id)
            assertEquals("🦉 Привет", events.filterIsInstance<ConsoleInput.Line>().single().text)
        }
    }

    @Test fun stderrFloodWhileStdoutIsBackpressuredPreservesAllFramesAndTheTrailingLine() = runBlocking {
        withPipes("""
            import sys
            for i in range(150):
                print(str(i) + 'x'*1024)
            sys.stderr.write('s'*500000 + 'authentication required')
            sys.stdout.write('tail')
        """) { pipes ->
            delay(300)
            repeat(150) { index ->
                assertEquals(index.toString() + "x".repeat(1024), (pipes.incoming.receive() as ConsoleInput.Line).text)
            }
            assertEquals("tail", (pipes.incoming.receive() as ConsoleInput.Line).text)
            val exit = pipes.awaitClosed()
            assertNull(exit.diagnostic)
            assertEquals(0, exit.code)
            assertFalse(pipes.canReuse)
        }
    }

    private suspend fun ConsolePipes.awaitClosed(): ConsoleInput.Closed = when (val input = incoming.receive()) {
        is ConsoleInput.Closed -> input
        is ConsoleInput.Fault -> throw AssertionError("Expected process exit, got ${input.reason}")
        else -> throw AssertionError("Expected process exit, got ${input.javaClass.simpleName}")
    }

    @Test fun aSlowExitAfterThePipesCloseStillReportsTheProcessFailure() = runBlocking {
        withPipes("""
            import os, sys, time
            os.close(0)
            print('ready')
            os.close(1)
            time.sleep(0.45)
            sys.stderr.write('Authentication Required')
            sys.exit(1)
        """) { pipes ->
            assertEquals("ready", (pipes.incoming.receive() as ConsoleInput.Line).text)
            pipes.write("request")
            val exit = pipes.awaitClosed()
            assertEquals(1, exit.code)
            assertEquals("authentication_required", exit.diagnostic)
        }
    }

    @Test fun aLiveProcessWithNoOutputStillReportsABoundedFailure() = runBlocking {
        withPipes("""
            import os, sys
            print('ready')
            os.close(1)
            sys.stdin.readline()
        """) { pipes ->
            assertEquals("ready", (pipes.incoming.receive() as ConsoleInput.Line).text)
            assertEquals("io_failed", (pipes.incoming.receive() as ConsoleInput.Fault).reason)
        }
    }

    @Test fun brokenWriterDoesNotHideAuthenticationOrStartupExitCodes() = runBlocking {
        for ((code, reason) in listOf(1 to "authentication_required", 127 to "codex_missing",
                72 to "workspace_missing", 73 to "lock_unavailable", 75 to "thread_busy")) {
            withPipes("""
                import os, sys
                os.close(0)
                print('ready')
                sys.stderr.write('Authentication Required\n' + 'x'*100000)
                sys.exit($code)
            """) { pipes ->
                assertEquals("ready", (pipes.incoming.receive() as ConsoleInput.Line).text)
                pipes.write("request")
                val exit = pipes.awaitClosed()
                assertEquals("authentication_required", exit.diagnostic)
                assertEquals(reason, exit.reason(EtaConsoleAgent.Codex, ready = false))
            }
        }
    }

    @Test fun descendantHoldingBothOutputPipesCannotDelayClosureOrLoseLastFrame() = runBlocking {
        val start = System.nanoTime()
        withPipes("""
            import subprocess, sys
            print('ready')
            sys.stdin.readline()
            subprocess.Popen(['sleep','4'], stdin=subprocess.DEVNULL)
            sys.stdout.write('tail')
            sys.stderr.write('Not logged in')
        """) { pipes ->
            assertEquals("ready", (pipes.incoming.receive() as ConsoleInput.Line).text)
            pipes.write("start")
            assertEquals("tail", (pipes.incoming.receive() as ConsoleInput.Line).text)
            val exit = pipes.awaitClosed()
            assertEquals("authentication_required", exit.diagnostic)
        }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 2_500)
    }

    @Test fun validatesIncomingFramesEvenWhenProcessImmediatelyExits() = runBlocking {
        for ((bytes, reason) in listOf("b'\\xff'" to "invalid_frame", "b'x'*(2*1024*1024+1)" to "frame_too_large")) {
            withPipes("import sys; sys.stdout.buffer.write($bytes)") { pipes ->
                assertEquals(reason, (pipes.incoming.receive() as ConsoleInput.Fault).reason)
                assertFalse(pipes.canReuse)
            }
        }
    }
}
