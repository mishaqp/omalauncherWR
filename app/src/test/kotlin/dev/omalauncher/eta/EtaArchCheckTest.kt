package dev.omalauncher.eta

import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaArchCheckTest {
    private val starts = AtomicInteger()

    private fun arch() = EtaArchTools(
        { true },
        { script -> ProcessBuilder("/bin/sh", "-c", script).start().also { starts.incrementAndGet() } },
        { it.destroyForcibly() },
    )

    @Test fun boundedTailKeepsUtf8AndPreservesOrdinaryCommandResults() {
        for (size in listOf(1, 3, 5, 37, 256, 4096)) {
            val stream = EtaCommandOutput(96)
            val small = "В начале 🏁"
            stream.append(small.toByteArray(), small.toByteArray().size)
            assertEquals(small to small.toByteArray().size, stream.decode())
            val bytes = ("語😄".repeat(300) + " финиш").toByteArray()
            val input = ByteArrayInputStream(bytes)
            val buffer = ByteArray(size)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                stream.append(buffer, n)
            }
            val (text, kept) = stream.decode()
            assertTrue(text.startsWith(small))
            assertTrue(text.endsWith("финиш"))
            assertTrue("…" in text && '�' !in text)
            assertTrue(kept <= 96 && text.toByteArray().size <= 96)
            assertEquals((bytes.size + small.toByteArray().size).toLong(), stream.total)
        }
    }

    @Test fun failedCommandDeliversBothEdgesExactlyOnceAndRedactsBeforeClipping() = runBlocking {
        val check = EtaArchCheck("sensitive provider id", "make test")
        check.redact = { it.replace("secret", "[redacted]") }
        val command = "printf start; head -c 70000 /dev/zero | tr '\\000' x; printf end; " +
            "printf secret >&2; head -c 70000 /dev/zero | tr '\\000' y >&2; printf failure >&2; exit 7"
        val result = withContext(check) { arch().execute("arch_run", JSONObject().put("command", command)) }
        val answer = JSONObject(result.text)
        assertTrue(result.isError)
        assertEquals(7, answer.getInt("exitCode"))
        assertTrue(answer.getString("stdout").endsWith("end"))
        assertTrue(answer.getString("stderr").endsWith("failure"))
        assertTrue(answer.getBoolean("stdoutTruncated") && answer.getBoolean("stderrTruncated"))
        val summary = check.takeSummary()!!
        assertTrue(summary.length <= 900 && "start" in summary && "end" in summary && "failure" in summary && "secret" !in summary)
        assertFalse("sensitive" in check.id)
        assertNull(check.takeSummary())
        assertEquals(1, starts.get())
    }

    @Test fun leavingTheObserverAndCancellingKeepsTheOriginalReceiptAndKillsTheChild() = runBlocking {
        val check = EtaArchCheck("one", "make test")
        check.redact = { it }
        var process: Process? = null
        val arch = EtaArchTools({ true }, { script -> ProcessBuilder("/bin/sh", "-c", script).start().also {
            starts.incrementAndGet()
            process = it
        } }, { it.destroyForcibly() })
        val request = JSONObject().put("command", "printf ready; exec sleep 45")
        val run = launch(check) { arch.execute("arch_run", request) }
        try {
            val snapshot = withTimeout(15_000) { check.progress.first { it != null && it.bytes >= 5 } }
            assertEquals(5L, snapshot?.bytes)
            assertEquals(snapshot?.bytes, check.progress.first()?.bytes)
            assertTrue(run.isActive)
        } finally {
            run.cancelAndJoin()
        }
        assertTrue(process!!.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, starts.get())
        assertTrue("ready" in check.takeSummary()!!)
        assertNull(check.takeSummary())
    }
}
