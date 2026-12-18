package dev.omalauncher.linux

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class EtaRootTest {
    @get:Rule val folder = TemporaryFolder()

    private val files get() = folder.root
    private var stopped = false

    private class Child(output: String, val code: Int? = null, val timedOut: Boolean = false) : Process() {
        val sent = ByteArrayOutputStream()
        private val received = output.byteInputStream()
        private val exit = CountDownLatch(if (code == null) 1 else 0)

        override fun getOutputStream() = sent
        override fun getInputStream() = received
        override fun getErrorStream() = "".byteInputStream()
        override fun waitFor(): Int { exit.await(); return exitValue() }
        override fun waitFor(timeout: Long, unit: TimeUnit) = !timedOut && exit.await(timeout, unit)
        override fun isAlive() = exit.count != 0L
        override fun exitValue() = if (isAlive) throw IllegalThreadStateException() else code ?: 0
        override fun destroy() = exit.countDown()
    }

    private fun backend(spawn: (String) -> Process): EtaRoot {
        val executable = File(files, "libeta-chroot.so").apply { writeText(""); setExecutable(true) }
        return EtaRoot(executable.parentFile!!, files, emptyList(), { listOf("PATH=/usr/bin") }, spawn) { stopped }
    }

    @Test
    fun revocationDuringHandshakePreventsStartSignal() {
        val child = Child("OML-ETA-ROOT\n")
        var valid = true
        val root = backend { valid = false; child }
        assertTrue(runCatching { root.start("true") { valid } }.exceptionOrNull() is IOException)
        assertEquals(0, child.sent.size())
        assertFalse(child.isAlive)
        val denied = backend { error("Revoked access must not start a process") }
        assertTrue(runCatching { denied.start("true") { false } }.exceptionOrNull() is IOException)
    }

    @Test
    fun rootIsOnlyRequestedExplicitlyWhileLinuxIsRunning() {
        val backend = backend { error("Unexpected su") }
        assertTrue(backend.supported)
        stopped = true
        assertEquals(EtaRootCheck.LinuxStopped, backend.check())
        assertTrue(runCatching { backend.start("unused") }.exceptionOrNull() is IOException)
    }

    @Test
    fun checkRequiresTheNativeHandshakeAndZeroExit() {
        val success = Child("OML-ETA-ROOT\n", 0)
        val root = backend {
            assertTrue("'check' ''" in it)
            success
        }
        assertEquals(EtaRootCheck.Ready, root.check())
        assertEquals(0, success.sent.size())
        assertEquals(EtaRootCheck.Unconfirmed, backend { Child("0\n", 0) }.check())
        assertEquals(EtaRootCheck.Unconfirmed, backend { Child("OML-ETA-ROOT\n", 1) }.check())
    }

    @Test
    fun rootCheckDistinguishesFailedStepsWithoutRetryingOrAssumingDenial() {
        var requests = 0
        val unavailable = backend { requests++; throw IOException("private failure") }
        assertEquals(EtaRootCheck.StartFailed, unavailable.check())
        assertEquals(1, requests)
        assertEquals(EtaRootCheck.Unconfirmed, backend { Child("", 1) }.check())
        assertEquals(EtaRootCheck.Unconfirmed, backend { Child("", 0) }.check())
        assertEquals(EtaRootCheck.ArchFailed, backend { Child("", 81) }.check())
        assertEquals(EtaRootCheck.AndroidFailed, backend { Child("", 82) }.check())
        assertEquals(EtaRootCheck.TimedOut, backend { Child("OML-ETA-ROOT\n", 0, timedOut = true) }.check())
    }

    @Test
    fun stoppedOrCancelledProbeCannotReportReady() {
        val cancelled = backend { error("Unexpected su") }
        Thread.currentThread().interrupt()
        try {
            assertEquals(EtaRootCheck.Cancelled, cancelled.check())
        } finally {
            Thread.interrupted()
        }
        assertEquals(EtaRootCheck.LinuxStopped, backend { stopped = true; Child("OML-ETA-ROOT\n", 0) }.check())
    }

    @Test
    fun handshakeIsConsumedAndDestroyRevokesLease() {
        val child = Child("OML-ETA-ROOT\nagent output")
        val cmd = "cd '/root/a; b' && run"
        val root = backend {
            assertTrue("'start' " + shellQuote(cmd) in it)
            assertTrue("'PATH=/usr/bin:/system/bin'" in it)
            child
        }
        val process = root.start(cmd)
        try {
            assertArrayEquals(byteArrayOf(1), child.sent.toByteArray())
            assertEquals("agent output", process.inputStream.reader().readText())
            val lease = files.listFiles()!!.single { it.extension == "lease" }
            process.destroy()
            assertFalse(lease.exists())
        } finally {
            child.destroy()
        }
    }

    @Test
    fun cancellationDuringAuthorizationCannotStartAnAgent() {
        val child = Child("OML-ETA-ROOT\n")
        val root = backend { stopped = true; child }
        assertTrue(runCatching { root.start("agent") }.exceptionOrNull() is IOException)
        assertFalse(child.isAlive)
        assertEquals(0, child.sent.size())
        assertFalse(files.listFiles()!!.any { it.extension == "lease" })
    }
}
