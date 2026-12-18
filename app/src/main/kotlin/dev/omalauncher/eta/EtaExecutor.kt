package dev.omalauncher.eta

import dev.omalauncher.Runtime
import dev.omalauncher.linux.killOwnedGuest
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal const val ANDROID_ROOT_RUN = "android_root_run"

internal class EtaRootPermit(val owner: String) {
    @Volatile var valid = true
        private set

    fun revoke() { valid = false }
}

internal class EtaExecutor(
    val running: () -> Boolean,
    val guest: (String) -> Process,
    val stopGuest: (Process) -> Unit,
    private val privileged: (String, () -> Boolean) -> Process = { _, _ -> throw IOException("Root unavailable") },
) {
    constructor(runtime: Runtime) : this(
        { runtime.linuxRunning },
        { runtime.proot.process(it).redirectErrorStream(false).start() },
        ::killOwnedGuest,
        runtime.proot::startEtaRoot,
    )

    fun consoleRoot(script: String): Process = privileged(script) { !Thread.currentThread().isInterrupted }

    suspend fun command(script: String, permit: EtaRootPermit?): Process {
        val scope = currentCoroutineContext()
        fun ready() = scope.isActive && running() && permit?.valid != false
        if (!ready()) throw IOException("Execution permission withdrawn")
        return if (permit == null) guest(script) else privileged("exec </dev/null\n$script", ::ready)
    }

    fun stopCommand(process: Process, permit: EtaRootPermit?) {
        if (permit == null) stopGuest(process) else process.destroyForcibly()
    }
}
