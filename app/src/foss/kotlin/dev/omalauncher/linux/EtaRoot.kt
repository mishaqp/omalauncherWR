package dev.omalauncher.linux

import dev.omalauncher.storage.PhoneStorage
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal class EtaRoot(
    nativeDir: File,
    private val filesDir: File,
    private val binds: List<Pair<String, File>>,
    private val environment: () -> List<String>,
    private val launchSu: (String) -> Process = ::etaSu,
    private val stopped: () -> Boolean,
) {
    private val binary = File(nativeDir, "libeta-chroot.so")
    private val sessions = mutableSetOf<Session>()
    private class CheckFailure(val result: EtaRootCheck) : IOException("Root unavailable")

    val supported get() = binary.canExecute()

    fun check(): EtaRootCheck = try {
        val probe = launch(null)
        try {
            when {
                !probe.waitFor(3, TimeUnit.SECONDS) -> EtaRootCheck.TimedOut
                stopped() -> EtaRootCheck.LinuxStopped
                probe.exitValue() != 0 -> EtaRootCheck.Unconfirmed
                else -> EtaRootCheck.Ready
            }
        } finally {
            if (probe.isAlive) probe.destroyForcibly()
            probe.outputStream.close()
            probe.inputStream.close()
            probe.errorStream.close()
        }
    } catch (e: IOException) {
        when {
            stopped() -> EtaRootCheck.LinuxStopped
            Thread.currentThread().isInterrupted -> EtaRootCheck.Cancelled
            e is CheckFailure -> e.result
            else -> EtaRootCheck.Failed
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        EtaRootCheck.Cancelled
    }

    fun start(script: String, authorized: () -> Boolean = { true }): Process = launch(script, authorized)

    private fun launch(script: String?, authorized: () -> Boolean = { true }): Process {
        if (!supported || stopped() || !authorized()) throw IOException("Root unavailable")
        val ticket = File.createTempFile("eta-root-", ".lease", filesDir)
        var child: Process? = null
        try {
            val command = etaRootCommand(binary, filesDir, ticket, binds, environment(), script)
            val session = synchronized(sessions) {
                if (stopped() || Thread.currentThread().isInterrupted) throw IOException("Linux stopped")
                val process = try {
                    launchSu(command)
                } catch (_: IOException) {
                    throw CheckFailure(EtaRootCheck.StartFailed)
                } catch (_: SecurityException) {
                    throw CheckFailure(EtaRootCheck.StartFailed)
                }
                child = process
                Session(process, ticket).also { sessions.add(it) }
            }
            session.awaitReady(authorized)
            if (script != null) {
                synchronized(sessions) {
                    if (stopped() || !ticket.isFile || Thread.currentThread().isInterrupted || !authorized()) throw IOException("Root revoked")
                    session.outputStream.write(1)
                    session.outputStream.flush()
                }
            }
            return session
        } catch (e: Exception) {
            ticket.delete()
            child?.destroyForcibly()
            if (e is InterruptedException) Thread.currentThread().interrupt()
            if (e is CheckFailure) throw e
            throw IOException("Root unavailable", e)
        }
    }

    fun stopAll() {
        val active = synchronized(sessions) { sessions.toList() }
        for (session in active) session.destroy()
        for (session in active) {
            if (!session.waitFor(3, TimeUnit.SECONDS)) session.destroyForcibly()
        }
    }

    private inner class Session(private val child: Process, private val ticket: File) : Process() {
        init {
            thread(name = "eta-root-exit", isDaemon = true) {
                child.waitFor()
                ticket.delete()
                synchronized(sessions) { sessions.remove(this@Session) }
            }
        }

        fun awaitReady(authorized: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            for (byte in "OML-ETA-ROOT\n".toByteArray()) {
                while (inputStream.available() == 0 && child.isAlive) {
                    if (!authorized() || !ticket.isFile && child.isAlive) throw CheckFailure(EtaRootCheck.Cancelled)
                    if (System.nanoTime() >= deadline) throw CheckFailure(EtaRootCheck.TimedOut)
                    Thread.sleep(25)
                }
                val received = inputStream.read()
                if (received != byte.toInt()) {
                    val code = if (received < 0 && !child.isAlive) child.exitValue() else null
                    throw CheckFailure(when (code) {
                        81 -> EtaRootCheck.ArchFailed
                        82 -> EtaRootCheck.AndroidFailed
                        else -> EtaRootCheck.Unconfirmed
                    })
                }
            }
        }

        override fun getInputStream() = child.inputStream
        override fun getOutputStream() = child.outputStream
        override fun getErrorStream() = child.errorStream
        override fun waitFor() = child.waitFor()
        override fun waitFor(timeout: Long, unit: TimeUnit) = child.waitFor(timeout, unit)
        override fun exitValue() = child.exitValue()
        override fun isAlive() = child.isAlive

        override fun destroy() {
            ticket.delete()
        }

        override fun destroyForcibly(): Process {
            destroy()
            if (!child.waitFor(5, TimeUnit.SECONDS)) child.destroyForcibly()
            return this
        }
    }
}

private fun etaSu(command: String): Process {
    val su = listOf("/system/bin/su", "/debug_ramdisk/su", "/sbin/su")
        .firstOrNull { File(it).canExecute() } ?: "/system/bin/su"
    return ProcessBuilder(su, "-c", command).apply {
        environment().apply {
            clear()
            put("PATH", "/system/bin")
            put("ANDROID_ROOT", "/system")
            put("ANDROID_DATA", "/data")
        }
    }.start()
}

internal fun etaRootCommand(
    binary: File,
    filesDir: File,
    ticket: File,
    binds: List<Pair<String, File>>,
    env: List<String>,
    script: String?,
): String {
    val args = buildList {
        add(binary.absolutePath)
        add(filesDir.canonicalPath)
        add(ticket.name)
        add(if (script == null) "check" else "start")
        add(script.orEmpty())
        add(binds.size.toString())
        for ((target, source) in binds) {
            add(target)
            add(if (target == PhoneStorage.GUEST) source.absolutePath else source.name)
        }
        addAll(env.map { if (it.startsWith("PATH=")) "$it:/system/bin" else it })
        add("ANDROID_ROOT=/system")
        add("ANDROID_DATA=/data")
    }
    return args.joinToString(" ", prefix = "exec ", transform = ::shellQuote)
}
