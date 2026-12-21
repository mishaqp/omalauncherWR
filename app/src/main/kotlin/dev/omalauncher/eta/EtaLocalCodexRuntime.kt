package dev.omalauncher.eta

import android.app.ActivityManager
import android.content.Context
import dev.omalauncher.Runtime
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.selects.selectUnbiased
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal data class EtaLocalSteerRequest(
    val receiptId: String,
    val text: String,
    val quote: EtaQuote? = null,
    val revisedPlan: EtaTurnPlan? = null,
)

internal class EtaLocalCodexFailure(
    val reason: String, val issue: EtaDiagnosticsIssue? = null, val readback: EtaCodexReadback? = null,
) : IOException(reason)
internal class EtaLocalCodexLimit(val reason: String, val partialAnswer: String, val continuation: String? = null) : IOException(reason)

internal enum class EtaConsoleEnvironment(val wire: String) { Proot("proot"), Chroot("chroot") }

internal data class EtaConsoleLaunch(
    val processMs: Long, val acquireMs: Long, val warm: Boolean, val fallback: Boolean,
    val environment: EtaConsoleEnvironment? = null,
)

private fun elapsedMs(since: Long) = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - since)

private const val CODEX_IDLE_MS = 5 * 60_000L

internal fun etaCodexIdleBudgetMs(available: Long, threshold: Long, lowMemory: Boolean): Long = when {
    lowMemory || available <= threshold -> 0L
    available - threshold >= 2L * 1024 * 1024 * 1024 -> 10 * 60_000L
    else -> CODEX_IDLE_MS
}

private fun codexIdleBudgetMs(context: Context): Long = try {
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    etaCodexIdleBudgetMs(memory.availMem, memory.threshold, memory.lowMemory)
} catch (_: RuntimeException) {
    60_000L
}

internal class EtaLocalCodexRuntime(
    private val running: () -> Boolean,
    private val start: (String) -> Process,
    private val stop: (Process) -> Unit,
    private val startupTimeoutMs: Long = 75_000,
    private val turnIdleTimeoutMs: Long? = null,
    private val compactionTimeoutMs: Long = 120_000L,
    private val warmIdleTimeoutMs: () -> Long = { CODEX_IDLE_MS },
    private val warmMemoryCheckMs: Long = 30_000L,
    private val startRoot: (String) -> Process = { throw EtaLocalCodexFailure("root_unavailable") },
) {
    constructor(runtime: Runtime, context: Context? = null) : this(
        runtime.etaExecutor.running,
        runtime.etaExecutor.guest,
        runtime.etaExecutor.stopGuest,
        warmIdleTimeoutMs = { context?.let(::codexIdleBudgetMs) ?: CODEX_IDLE_MS },
        startRoot = runtime.etaExecutor::consoleRoot,
    )

    private data class AgentProcess(
        val pipes: ConsolePipes, val protocol: EtaConsoleProtocol, val processMs: Long, val root: Process?,
    )
    private data class WarmScope(val conversationId: String, val folder: String, val cli: EtaConsoleAgent)
    private class WarmSession(val scope: WarmScope, val agent: AgentProcess, val generation: Long, val probeGuestPermissions: Boolean) {
        val protocol = agent.protocol
        var inheritedPermissions = false
        var initialization: Deferred<Unit>? = null
        var thread: String? = null
        var settings: EtaConsoleSettings? = null
        var expiry: Job? = null
    }

    private val warmLock = Mutex()
    private val warmGeneration = AtomicLong()
    private val warmWorker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idleSession: WarmSession? = null
    private var borrowed = false

    suspend fun warm(
        conversationId: String, cwd: String?, probeGuestPermissions: Boolean = false, agent: EtaConsoleAgent = EtaConsoleAgent.Codex,
        accessMode: EtaAccessMode = EtaAccessMode.Default,
    ) {
        if (accessMode != EtaAccessMode.Default || agent == EtaConsoleAgent.OpenCode) return closeWarm()
        val scope = WarmScope(conversationId, cwd ?: EtaWorkspace.HOME, agent)
        val generation = warmGeneration.get()
        withContext(Dispatchers.IO) {
            warmLock.withLock {
                if (!running() || borrowed || generation != warmGeneration.get()) return@withLock
                val budget = warmIdleTimeoutMs()
                if (budget <= 0L) {
                    removeIdle()?.let { closeWarmAgent(it) }
                    return@withLock
                }
                val idle = idleSession
                if (idle?.scope == scope && idle.generation == generation && idle.agent.pipes.canReuse &&
                    idle.initialization?.isCancelled != true && (idle.thread != null || idle.probeGuestPermissions == probeGuestPermissions)) {
                    keepIdle(idle, budget)
                    return@withLock
                }
                removeIdle()?.let { closeWarmAgent(it) }
                ensureActive()
                if (generation != warmGeneration.get()) return@withLock
                val codex = newWarmSession(scope, generation, probeGuestPermissions)
                codex.initialization = warmWorker.async { initializeWarmAgent(codex) }
                keepIdle(codex, budget)
            }
        }
    }

    private suspend fun initializeWarmAgent(codex: WarmSession) {
        safeProtocol {
            when (val protocol = codex.protocol) {
                is EtaLocalCodexProtocol -> protocol.prepare(codex.probeGuestPermissions)
                is EtaQwenProtocol -> protocol.prepare()
            }
        }
        withTimeoutOrNull(startupTimeoutMs) {
            while (!codex.protocol.prepared) {
                when (val input = codex.agent.pipes.incoming.receive()) {
                    is ConsoleInput.Line -> safeProtocol { codex.protocol.read(input.text) }.forEach { event ->
                        if (event is EtaLocalCodexEvent.Failed) throw EtaLocalCodexFailure(event.reason, event.issue)
                    }
                    is ConsoleInput.Fault -> throw EtaLocalCodexFailure(input.reason)
                    is ConsoleInput.Closed -> throw EtaLocalCodexFailure(input.reason(codex.scope.cli, ready = false))
                    else -> throw EtaLocalCodexFailure("protocol_error")
                }
            }
        } ?: throw EtaLocalCodexFailure("startup_timeout")
    }

    suspend fun canRemainWarm(): Boolean = withContext(Dispatchers.IO) {
        running() && warmIdleTimeoutMs() > 0L
    }

    fun discardWarm() {
        val generation = warmGeneration.incrementAndGet()
        warmWorker.launch {
            try {
                closeWarmBefore(generation)
            } catch (_: EtaLocalCodexFailure) {
                return@launch
            }
        }
    }

    suspend fun closeWarm(): Unit = closeWarmBefore(warmGeneration.incrementAndGet())

    private suspend fun closeWarmBefore(generation: Long): Unit = withContext(Dispatchers.IO + NonCancellable) {
        warmLock.withLock {
            if (idleSession?.generation?.let { it < generation } == true) {
                removeIdle()?.let { closeWarmAgent(it) }
            }
        }
    }

    private fun removeIdle(): WarmSession? {
        val previous = idleSession
        idleSession = null
        previous?.expiry?.cancel()
        previous?.expiry = null
        return previous
    }

    private fun keepIdle(codex: WarmSession, budget: Long = warmIdleTimeoutMs()) {
        codex.expiry?.cancel()
        idleSession = codex
        codex.expiry = warmWorker.launch {
            var elapsed = 0L
            var limit = budget
            while (elapsed < limit && codex.agent.pipes.canReuse && codex.initialization?.isCancelled != true) {
                val interval = minOf(warmMemoryCheckMs, limit - elapsed)
                delay(interval)
                elapsed += interval
                if (elapsed < limit) limit = minOf(limit, warmIdleTimeoutMs())
            }
            warmLock.withLock {
                if (idleSession !== codex || codex.expiry !== coroutineContext[Job]) return@withLock
                idleSession = null
                codex.expiry = null
                try {
                    closeWarmAgent(codex)
                } catch (_: EtaLocalCodexFailure) {
                    return@withLock
                }
            }
        }
    }

    private fun newWarmSession(scope: WarmScope, generation: Long, probeGuestPermissions: Boolean = false) =
        WarmSession(scope, startAgent(scope.conversationId, scope.folder, scope.cli), generation, probeGuestPermissions)

    private suspend fun closeWarmAgent(codex: WarmSession, interrupt: Boolean = false) = withContext(NonCancellable) {
        codex.initialization?.cancelAndJoin()
        closeAgent(codex.agent, interrupt)
    }

    suspend fun run(
        conversationId: String,
        resume: String?,
        cwd: String?,
        instructions: String,
        prompt: String,
        attachments: List<EtaAttachment>,
        model: String? = null,
        effort: EtaReasoningEffort? = null,
        onEvent: suspend (EtaLocalCodexEvent) -> Unit,
        approve: suspend (EtaLocalCodexEvent.Approval) -> Boolean,
        agent: EtaConsoleAgent = EtaConsoleAgent.Codex,
        steering: ReceiveChannel<EtaLocalSteerRequest>? = null,
        inheritApprovalOnResume: Boolean = false,
        fullAccess: Boolean = false,
        settings: EtaConsoleSettings = EtaConsoleSettings(model, effort?.wire),
        ask: suspend (EtaLocalCodexEvent.Approval) -> Map<Int, String>? = {
            if (it.codexInput != null) throw EtaLocalCodexFailure("permission_unavailable")
            null
        },
        visualOnly: Boolean = false,
        workshopOnly: Boolean = false,
        retainSession: Boolean = false,
        catalogue: EtaConsoleCatalogue? = null,
        launcherContext: String? = null,
        onAccepted: (suspend (EtaCodexReadback) -> Unit)? = null,
        startupStartedNanos: Long = System.nanoTime(),
        onLaunch: (suspend (EtaConsoleLaunch) -> Unit)? = null,
        accessMode: EtaAccessMode = if (fullAccess) EtaAccessMode.Arch else EtaAccessMode.Default,
        clientUserMessageId: String? = null,
        reconnect: EtaCodexReconnect? = null,
        onWorkshopUsage: ((JSONObject) -> Unit)? = null,
    ): String {
        val folder = cwd ?: EtaWorkspace.HOME
        if (resume != null && !agent.validThreadId(resume)) throw EtaLocalCodexFailure("resume_failed")
        val caller = currentCoroutineContext().minusKey(Job)
        val mode = if (visualOnly || workshopOnly) EtaAccessMode.Default else accessMode
        val noTools = visualOnly || workshopOnly || mode == EtaAccessMode.ReadOnly
        val acquiring = System.nanoTime()
        suspend fun launched(processMs: Long, warm: Boolean, fallback: Boolean) {
            if (onLaunch == null) return
            val environment = if (mode.android) EtaConsoleEnvironment.Chroot else EtaConsoleEnvironment.Proot
            val timing = EtaConsoleLaunch(processMs, elapsedMs(acquiring), warm, fallback, environment)
            withContext(caller) { onLaunch(timing) }
        }
        val coldRoute = if (resume == null) EtaCodexSessionOpen.ColdStart else EtaCodexSessionOpen.ColdResume
        suspend fun onOpening(route: EtaCodexSessionOpen) {
            withContext(caller) { onEvent(EtaLocalCodexEvent.CodexOpening(route)) }
        }
        suspend fun request(): String {
            if (retainSession && !noTools && mode == EtaAccessMode.Default && agent != EtaConsoleAgent.OpenCode) {
                val scope = WarmScope(conversationId, folder, agent)
                return withWarmSession(scope, warmGeneration.get(), resume, instructions, inheritApprovalOnResume, mode.full, settings,
                    startupStartedNanos, ::onOpening, ::launched) { codex, initialReady ->
                    pump(codex.agent.pipes, codex.protocol, caller, { event ->
                        if (event is EtaLocalCodexEvent.Ready) codex.thread = event.threadId
                        onEvent(event)
                    }, approve, ask, agent, steering, false, startupStartedNanos, initialReady, onAccepted, reconnect) {
                        safeProtocol { configureTurn(codex.protocol, prompt, attachments, settings, catalogue, launcherContext, clientUserMessageId) }
                    }
                }
            }
            closeWarm()
            return withAgent(conversationId, folder, agent, visualOnly = visualOnly || workshopOnly && agent == EtaConsoleAgent.Qwen,
                workshopOnly = workshopOnly, accessMode = mode, onStarted = { launched(it, false, false) }) { pipes, protocol ->
                if (workshopOnly || mode == EtaAccessMode.ReadOnly) when (protocol) {
                    is EtaLocalCodexProtocol -> protocol.onWorkshopUsage = onWorkshopUsage
                    is EtaQwenProtocol -> protocol.onWorkshopUsage = onWorkshopUsage
                }
                if (agent == EtaConsoleAgent.Codex && !noTools) onOpening(coldRoute)
                safeProtocol {
                    protocol.open(if (noTools) null else resume, folder, instructions,
                        inheritApprovalOnResume = inheritApprovalOnResume && !noTools && mode == EtaAccessMode.Default,
                        fullAccess = mode.full)
                }
                pump(pipes, protocol, caller, onEvent, approve, ask, agent, steering, noTools, startupStartedNanos,
                    onAccepted = onAccepted, reconnect = reconnect.takeUnless { noTools }) {
                    safeProtocol { configureTurn(protocol, prompt, attachments, settings, catalogue, launcherContext, clientUserMessageId) }
                }
            }
        }
        return try {
            request()
        } catch (failure: EtaLocalCodexFailure) {
            val key = failure.readback ?: throw failure
            val saved = if (failure.reason == "turn_timeout") {
                withTimeoutOrNull(3_000) { readSavedReply(conversationId, folder, key) }
            } else readSavedReply(conversationId, folder, key)
            if (saved == null) throw failure
            onEvent(saved)
            saved.text
        }
    }

    internal suspend fun readSavedReply(
        conversationId: String, folder: String, key: EtaCodexReadback,
    ): EtaLocalCodexEvent.Done? {
        currentCoroutineContext().ensureActive()
        if (!key.valid) return null
        return try {
            withTimeoutOrNull(minOf(12_000L, startupTimeoutMs)) {
                closeWarm()
                withAgent(conversationId, folder, EtaConsoleAgent.Codex) { pipes, protocol ->
                    val codex = protocol as EtaLocalCodexProtocol
                    safeProtocol { codex.openForReadback(key) }
                    readLastReply(pipes, codex)
                }
            }
        } catch (lookup: EtaLocalCodexFailure) {
            if (lookup.reason == "stop_unconfirmed") throw lookup
            null
        }
    }

    private suspend fun readLastReply(pipes: ConsolePipes, protocol: EtaLocalCodexProtocol): EtaLocalCodexEvent.Done? {
        while (true) {
            val line = pipes.incoming.receive() as? ConsoleInput.Line ?: return null
            for (event in safeProtocol { protocol.read(line.text) }) {
                return event as? EtaLocalCodexEvent.Done
            }
        }
    }

    private fun WarmSession.compatible(
        resume: String?, instructions: String, inheritApprovalOnResume: Boolean, fullAccess: Boolean, settings: EtaConsoleSettings,
    ): Boolean {
        if (thread == null) return scope.cli == EtaConsoleAgent.Qwen || probeGuestPermissions == (resume != null && inheritApprovalOnResume && !fullAccess)
        if (thread != resume || resume == null || this.settings != settings || inheritedPermissions != inheritApprovalOnResume) return false
        return when (val p = protocol) {
            is EtaLocalCodexProtocol -> p.canReuse(resume, scope.folder, instructions, inheritApprovalOnResume, fullAccess)
            is EtaQwenProtocol -> p.canReuse(resume, scope.folder, fullAccess) && agent.pipes.incoming.tryReceive().isFailure
            else -> false
        }
    }

    private suspend fun WarmSession.initialized(started: Long): Boolean {
        val pending = initialization ?: return true
        val waitMs = minOf(8_000L, (startupTimeoutMs - elapsedMs(started)) / 2)
        return try {
            withTimeoutOrNull(waitMs) { pending.await(); true } == true
        } catch (_: EtaLocalCodexFailure) {
            false
        }
    }

    private suspend fun withWarmSession(
        scope: WarmScope,
        generation: Long,
        resume: String?,
        instructions: String,
        inheritApprovalOnResume: Boolean,
        fullAccess: Boolean,
        settings: EtaConsoleSettings,
        started: Long,
        onOpening: suspend (EtaCodexSessionOpen) -> Unit,
        launched: suspend (Long, Boolean, Boolean) -> Unit,
        operation: suspend (WarmSession, EtaLocalCodexEvent.Ready?) -> String,
    ): String = withContext(Dispatchers.IO) {
        var owned = warmLock.withLock {
            ensureActive()
            if (!running()) throw EtaLocalCodexFailure("linux_stopped")
            if (borrowed) throw EtaLocalCodexFailure("thread_busy")
            borrowed = true
            removeIdle()
        }
        var reusable = false
        try {
            val previous = owned
            val candidate = previous?.takeIf {
                it.scope == scope && it.generation == generation && it.agent.pipes.canReuse &&
                    it.compatible(resume, instructions, inheritApprovalOnResume, fullAccess, settings)
            }
            val warmed = candidate?.takeIf {
                it.initialized(started) && it.agent.pipes.canReuse && generation == warmGeneration.get()
            }
            val session = warmed ?: run {
                owned = null
                previous?.let { closeWarmAgent(it) }
                ensureActive()
                if (!running()) throw EtaLocalCodexFailure("linux_stopped")
                if (elapsedMs(started) >= startupTimeoutMs) throw EtaLocalCodexFailure("startup_timeout")
                newWarmSession(scope, generation).also { owned = it }
            }
            launched(session.agent.processMs, warmed != null, candidate != null && warmed == null)
            if (scope.cli == EtaConsoleAgent.Codex) onOpening(when {
                session.thread != null -> EtaCodexSessionOpen.ReusedThread
                session.initialization != null -> EtaCodexSessionOpen.Prewarmed
                resume != null -> EtaCodexSessionOpen.ColdResume
                else -> EtaCodexSessionOpen.ColdStart
            })
            val initialReady = safeProtocol {
                val protocol = session.protocol
                when {
                    session.thread == null -> {
                        protocol.open(resume, scope.folder, instructions, inheritApprovalOnResume, fullAccess)
                        null
                    }
                    protocol is EtaLocalCodexProtocol -> protocol.reopen(checkNotNull(resume))
                    protocol is EtaQwenProtocol -> protocol.reuse(instructions)
                    else -> throw EtaLocalCodexFailure("protocol_error")
                }
            }
            val result = operation(session, initialReady)
            ensureActive()
            session.settings = settings
            session.inheritedPermissions = inheritApprovalOnResume
            reusable = result.isNotBlank() && session.thread != null &&
                session.compatible(session.thread, instructions, inheritApprovalOnResume, fullAccess, settings)
            result
        } finally {
            withContext(NonCancellable) {
                warmLock.withLock {
                    borrowed = false
                    owned?.let { session ->
                        if (reusable && generation == warmGeneration.get() && running() && session.agent.pipes.canReuse) keepIdle(session)
                        else closeWarmAgent(session, interrupt = !reusable)
                    }
                }
            }
        }
    }

    private fun configureTurn(
        protocol: EtaConsoleProtocol, prompt: String, attachments: List<EtaAttachment>,
        settings: EtaConsoleSettings, catalogue: EtaConsoleCatalogue?, launcherContext: String?, clientUserMessageId: String?,
    ) {
        if (protocol is EtaLocalCodexProtocol) protocol.configuredTurn(prompt, attachments, settings, catalogue, launcherContext, clientUserMessageId)
        else protocol.configuredTurn(prompt, attachments, settings)
    }

    suspend fun compactCodex(
        conversationId: String, threadId: String, cwd: String?,
        inheritApprovalOnResume: Boolean = false, fullAccess: Boolean = false,
    ) {
        if (!etaLocalCodexThreadIdValid(threadId)) throw EtaLocalCodexFailure("resume_failed")
        closeWarm()
        val folder = cwd ?: EtaWorkspace.HOME
        withAgent(conversationId, folder, EtaConsoleAgent.Codex) { pipes, protocol ->
            val codex = protocol as EtaLocalCodexProtocol
            safeProtocol { codex.openForCompaction(threadId, folder, inheritApprovalOnResume, fullAccess) }
            withTimeoutOrNull(startupTimeoutMs) { awaitCompaction(pipes, codex, threadId, ready = false) }
                ?: throw EtaLocalCodexFailure("startup_timeout")
            safeProtocol { codex.compact() }
            withTimeoutOrNull(compactionTimeoutMs) { awaitCompaction(pipes, codex, threadId, ready = true) }
                ?: throw EtaLocalCodexFailure("compact_unconfirmed")
        }
    }

    private suspend fun awaitCompaction(pipes: ConsolePipes, protocol: EtaLocalCodexProtocol, thread: String, ready: Boolean) {
        while (true) when (val input = pipes.incoming.receive()) {
            is ConsoleInput.Closed -> throw EtaLocalCodexFailure(input.reason(EtaConsoleAgent.Codex, ready))
            is ConsoleInput.Fault -> throw EtaLocalCodexFailure(input.reason)
            is ConsoleInput.Line -> for (event in safeProtocol { protocol.read(input.text) }) {
                when (event) {
                    is EtaLocalCodexEvent.Ready -> {
                        if (!ready && event.threadId == thread) return
                        throw EtaLocalCodexFailure("resume_failed")
                    }
                    EtaLocalCodexEvent.Compacted -> {
                        if (ready) return
                        throw EtaLocalCodexFailure("compact_unconfirmed")
                    }
                    is EtaLocalCodexEvent.Failed -> throw EtaLocalCodexFailure(event.reason, event.issue)
                    else -> throw EtaLocalCodexFailure("compact_unconfirmed")
                }
            }
            else -> throw EtaLocalCodexFailure("protocol_error")
        }
    }

    suspend fun options(cwd: String?, agent: EtaConsoleAgent, model: String? = null, workshopOnly: Boolean = false): EtaConsoleCatalogue {
        val folder = cwd ?: EtaWorkspace.HOME
        val lock = when (agent) {
            EtaConsoleAgent.Codex -> if (workshopOnly) "00000000-0000-4000-8000-000000000036" else "00000000-0000-4000-8000-000000000034"
            EtaConsoleAgent.Qwen -> if (workshopOnly) "00000000-0000-4000-8000-000000000037" else "00000000-0000-4000-8000-000000000035"
            EtaConsoleAgent.OpenCode -> "00000000-0000-4000-8000-000000000038"
        }
        return withAgent(lock, folder, agent, visualOnly = workshopOnly && agent == EtaConsoleAgent.Qwen,
            workshopOnly = workshopOnly) { pipes, protocol ->
            safeProtocol { protocol.openOptions(folder, model) }
            withTimeoutOrNull(startupTimeoutMs) { readOptions(pipes, protocol, agent) }
                ?: throw EtaLocalCodexFailure("startup_timeout")
        }
    }

    private suspend fun readOptions(pipes: ConsolePipes, protocol: EtaConsoleProtocol, agent: EtaConsoleAgent): EtaConsoleCatalogue {
        while (true) {
            when (val input = pipes.incoming.receive()) {
                is ConsoleInput.Closed -> throw EtaLocalCodexFailure(input.reason(agent, ready = false))
                is ConsoleInput.Fault -> throw EtaLocalCodexFailure(input.reason)
                is ConsoleInput.Line -> for (event in safeProtocol { protocol.read(input.text) }) {
                    when (event) {
                        is EtaLocalCodexEvent.Options -> return event.catalogue
                        is EtaLocalCodexEvent.Failed -> throw EtaLocalCodexFailure(event.reason, event.issue)
                        is EtaLocalCodexEvent.Approval -> throw EtaLocalCodexFailure("protocol_error")
                        else -> Unit
                    }
                }
                else -> Unit
            }
        }
    }

    private suspend fun <T> withAgent(
        conversationId: String,
        folder: String,
        agent: EtaConsoleAgent,
        visualOnly: Boolean = false,
        workshopOnly: Boolean = false,
        accessMode: EtaAccessMode = EtaAccessMode.Default,
        onStarted: (suspend (Long) -> Unit)? = null,
        operation: suspend (ConsolePipes, EtaConsoleProtocol) -> T,
    ): T {
        return withContext(Dispatchers.IO) {
            ensureActive()
            var owned: AgentProcess? = null
            var completed = false
            try {
                if (accessMode.android) {
                    runInterruptible { owned = startAgent(conversationId, folder, agent, visualOnly, workshopOnly, accessMode) }
                } else {
                    owned = startAgent(conversationId, folder, agent, visualOnly, workshopOnly, accessMode)
                }
                ensureActive()
                val process = checkNotNull(owned)
                onStarted?.invoke(process.processMs)
                operation(process.pipes, process.protocol).also { completed = true }
            } finally {
                owned?.let { closeAgent(it, interrupt = !completed) }
            }
        }
    }

    private fun startAgent(
        conversationId: String, folder: String, agent: EtaConsoleAgent,
        visualOnly: Boolean = false, workshopOnly: Boolean = false,
        accessMode: EtaAccessMode = EtaAccessMode.Default,
    ): AgentProcess {
        if (!EtaWorkspace.valid(folder)) throw EtaLocalCodexFailure("workspace_missing")
        if (conversationId != "legacy" && !EtaConsoleAgent.Codex.validThreadId(conversationId)) throw EtaLocalCodexFailure("invalid_conversation")
        if (!running()) throw EtaLocalCodexFailure("linux_stopped")
        if ((workshopOnly || visualOnly) && (accessMode.android || agent == EtaConsoleAgent.OpenCode)) {
            throw EtaLocalCodexFailure("permission_unavailable")
        }
        val argv = etaConsoleArguments(agent, visualOnly, accessMode)
        val script = etaLockedAgentCommand(conversationId, folder, agent, argv)
        val launching = System.nanoTime()
        val process = try {
            if (accessMode.android) startRoot(script) else start(script)
        } catch (_: IOException) {
            throw EtaLocalCodexFailure(when {
                !running() -> "linux_stopped"
                accessMode.android -> "root_unavailable"
                else -> "launch_failed"
            })
        }
        try {
            val pipes = ConsolePipes(process)
            val protocol = when (agent) {
                EtaConsoleAgent.Codex -> EtaLocalCodexProtocol(workshopOnly, pipes::writeTurn, pipes::write)
                    .apply { configureAccess(accessMode) }
                EtaConsoleAgent.Qwen, EtaConsoleAgent.OpenCode -> EtaQwenProtocol(pipes::writeTurn, pipes::write).apply {
                    if (agent == EtaConsoleAgent.OpenCode) configureOpenCode()
                    configureAccess(accessMode)
                }
            }
            return AgentProcess(pipes, protocol, elapsedMs(launching), process.takeIf { accessMode.android })
        } catch (failure: Exception) {
            if (accessMode.android) process.destroyForcibly() else stop(process)
            throw failure
        }
    }

    private suspend fun closeAgent(process: AgentProcess, interrupt: Boolean) = withContext(NonCancellable) {
        try {
            if (interrupt) {
                process.root?.destroy()
                process.protocol.interrupt()
            }
        } catch (_: IOException) {
            Unit
        } finally {
            process.pipes.close { if (process.root != null) it.destroyForcibly() else stop(it) }
        }
    }

    private suspend fun pump(
        pipes: ConsolePipes,
        protocol: EtaConsoleProtocol,
        caller: CoroutineContext,
        onEvent: suspend (EtaLocalCodexEvent) -> Unit,
        approve: suspend (EtaLocalCodexEvent.Approval) -> Boolean,
        ask: suspend (EtaLocalCodexEvent.Approval) -> Map<Int, String>?,
        agent: EtaConsoleAgent,
        steering: ReceiveChannel<EtaLocalSteerRequest>?,
        visualOnly: Boolean,
        started: Long,
        initialReady: EtaLocalCodexEvent.Ready? = null,
        onAccepted: (suspend (EtaCodexReadback) -> Unit)? = null,
        reconnect: EtaCodexReconnect? = null,
        startTurn: () -> Unit,
    ): String = coroutineScope {
        val awaitingApproval = linkedMapOf<String, EtaLocalCodexEvent.Approval>()
        val approvalToken = Any()
        var responder: Job? = null
        var visibleApproval: String? = null
        suspend fun showNextApproval() {
            val question = awaitingApproval.values.firstOrNull { it.blocking } ?: awaitingApproval.values.firstOrNull()
            if (visibleApproval == question?.id) return
            responder?.cancelAndJoin()
            visibleApproval = question?.id
            if (question == null) return
            responder = launch(caller) {
                val choice = try {
                    if (question.question != null) ConsoleInput.QuestionAnswer(approvalToken, question.id, question.question, ask(question))
                    else ConsoleInput.Answer(approvalToken, question.id, approve(question))
                } catch (_: CancellationException) {
                    ensureActive()
                    if (question.codexInput != null) throw EtaLocalCodexFailure("permission_unavailable")
                    if (question.question != null) ConsoleInput.QuestionAnswer(approvalToken, question.id, question.question, null)
                    else ConsoleInput.Answer(approvalToken, question.id, false)
                }
                pipes.incoming.send(choice)
            }
        }
        var ready = false
        var qwenWritten = false
        var qwenActive = false
        suspend fun markQwenWritten() {
            if (qwenWritten) return
            qwenWritten = true
            withContext(caller) { onEvent(EtaLocalCodexEvent.TurnSent) }
        }
        var control = steering
        var pendingReceipt: String? = null
        var lastProgress = started
        suspend fun disconnected(reason: String): EtaLocalCodexFailure {
            val cause = EtaCodexFailureCode.decode(reason)
            val key = if (!visualOnly && pendingReceipt == null && awaitingApproval.isEmpty() && cause?.canCheckReply == true) {
                (protocol as? EtaLocalCodexProtocol)?.interruptedTurn()
            } else null
            if (key != null && cause != null) withContext(caller) { onEvent(EtaLocalCodexEvent.CheckingReply(cause)) }
            return EtaLocalCodexFailure(reason, readback = key)
        }
        fun startReady() {
            if (ready) throw EtaLocalCodexFailure("protocol_error")
            ready = true
            ensureActive()
            if (elapsedMs(started) >= startupTimeoutMs) throw EtaLocalCodexFailure("startup_timeout")
            startTurn()
            lastProgress = System.nanoTime()
        }
        suspend fun receive(): ConsoleInput {
            val requests = control ?: return pipes.incoming.receive()
            return selectUnbiased {
                pipes.incoming.onReceive { it }
                requests.onReceiveCatching { result ->
                    result.getOrNull()?.let { ConsoleInput.Steer(it) } ?: ConsoleInput.SteeringClosed
                }
            }
        }
        try {
            if (elapsedMs(started) >= startupTimeoutMs) throw EtaLocalCodexFailure("startup_timeout")
            if (initialReady != null) {
                withContext(caller) { onEvent(initialReady) }
                startReady()
            }
            var result: String? = null
            while (result == null) {
                ensureActive()
                val timeout = when {
                    !protocol.promptSent -> startupTimeoutMs - elapsedMs(started)
                    awaitingApproval.values.any { it.blocking } -> null
                    else -> turnIdleTimeoutMs?.minus(elapsedMs(lastProgress))
                }
                val input = if (timeout == null) receive() else {
                    withTimeoutOrNull(timeout) { receive() }
                        ?: throw disconnected(if (protocol.promptSent) "turn_timeout" else "startup_timeout")
                }
                when (input) {
                    ConsoleInput.SteeringClosed -> control = null
                    is ConsoleInput.TurnWritten -> {
                        if (protocol is EtaQwenProtocol) markQwenWritten()
                        else (protocol as? EtaLocalCodexProtocol)?.turnWritten(input.id)?.let { event ->
                            withContext(caller) { onEvent(event) }
                        }
                    }
                    is ConsoleInput.Steer -> {
                        val request = input.request
                        if (pendingReceipt == request.receiptId) continue
                        val input = request.quote?.promptWith(request.text) ?: request.text
                        if (safeProtocol { protocol.steer(receiptId = request.receiptId, text = input) }) {
                            pendingReceipt = request.receiptId
                        } else {
                            withContext(caller) { onEvent(EtaLocalCodexEvent.SteerResult(request.receiptId, false)) }
                        }
                    }
                    is ConsoleInput.Answer -> {
                        if (input.token !== approvalToken || awaitingApproval.remove(input.id) == null) continue
                        safeProtocol { protocol.answer(input.id, input.allow) }
                    }
                    is ConsoleInput.QuestionAnswer -> {
                        if (input.token !== approvalToken || awaitingApproval.remove(input.id) == null) continue
                        if (!safeProtocol { protocol.answerQuestion(input.id, input.answers) }) throw EtaLocalCodexFailure("protocol_error")
                        input.answers?.let { answers ->
                            withContext(caller) { onEvent(EtaLocalCodexEvent.QuestionAnswered(input.question, answers)) }
                        }
                    }
                    is ConsoleInput.Closed -> throw disconnected(input.reason(agent, ready))
                    is ConsoleInput.Fault -> throw disconnected(input.reason)
                    is ConsoleInput.Line -> {
                        val before = protocol.progressSequence
                        val sent = protocol.promptSent
                        val events = safeProtocol { protocol.read(input.text) }
                        if (protocol is EtaLocalCodexProtocol && awaitingApproval.isNotEmpty()) {
                            awaitingApproval.keys.removeAll { !protocol.isPendingApproval(it) }
                        }
                        val progress = protocol.progressSequence != before
                        if (progress || (!sent && protocol.promptSent)) lastProgress = System.nanoTime()
                        if (protocol is EtaQwenProtocol && sent && (progress || events.isNotEmpty())) {
                            markQwenWritten()
                            if (progress && !qwenActive) {
                                qwenActive = true
                                if (events.isEmpty()) withContext(caller) { onEvent(EtaLocalCodexEvent.ModelActivity) }
                            }
                        }
                        for (event in events) {
                            if (event is EtaLocalCodexEvent.SteerResult && event.receiptId == pendingReceipt) pendingReceipt = null
                            if (visualOnly && (event is EtaLocalCodexEvent.Approval || event is EtaLocalCodexEvent.Activity && event.kind != "retry")) {
                                throw EtaLocalCodexFailure("visual_tool_requested")
                            }
                            if (event is EtaLocalCodexEvent.Failed && protocol is EtaLocalCodexProtocol &&
                                pendingReceipt == null && visibleApproval == null && awaitingApproval.isEmpty() &&
                                reconnect?.resume(protocol, pipes, caller, event) == true) {
                                lastProgress = System.nanoTime()
                                continue
                            }
                            withContext(caller) {
                                onEvent(event)
                                if (event == EtaLocalCodexEvent.TurnAccepted && !visualOnly && onAccepted != null) {
                                    (protocol as? EtaLocalCodexProtocol)?.interruptedTurn()?.let { onAccepted(it) }
                                }
                            }
                            when (event) {
                                is EtaLocalCodexEvent.Ready -> startReady()
                                is EtaLocalCodexEvent.Approval -> {
                                    if (awaitingApproval.size >= ETA_CODEX_PENDING_APPROVAL_LIMIT) throw EtaLocalCodexFailure("approval_overflow")
                                    awaitingApproval[event.id] = event
                                }
                                is EtaLocalCodexEvent.Done -> result = event.text
                                is EtaLocalCodexEvent.Limited -> throw EtaLocalCodexLimit(event.reason, event.text, event.continuation)
                                is EtaLocalCodexEvent.Failed -> throw EtaLocalCodexFailure(event.reason, event.issue)
                                EtaLocalCodexEvent.Interrupted -> throw CancellationException("Local console turn interrupted")
                                else -> Unit
                            }
                        }
                    }
                }
                if (result == null && (visibleApproval != null || awaitingApproval.isNotEmpty())) showNextApproval()
                if (input is ConsoleInput.Answer || input is ConsoleInput.QuestionAnswer) lastProgress = System.nanoTime()
            }
            result
        } finally {
            responder?.cancel()
            pendingReceipt?.let { id ->
                withContext(caller + NonCancellable) { onEvent(EtaLocalCodexEvent.SteerResult(id, null)) }
            }
        }
    }

    private inline fun <T> safeProtocol(action: () -> T): T = try {
        action()
    } catch (e: EtaLocalCodexFailure) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw EtaLocalCodexFailure("protocol_error")
    }
}

internal fun etaConsoleArguments(
    agent: EtaConsoleAgent, visualOnly: Boolean, accessMode: EtaAccessMode = EtaAccessMode.Default,
): List<String> {
    if (agent == EtaConsoleAgent.OpenCode) return etaOpenCodeArgv(accessMode)
    if (agent == EtaConsoleAgent.Qwen && (visualOnly || accessMode == EtaAccessMode.ReadOnly)) {
        return listOf(agent.bin, "--acp", "--core-tools=__omalauncher_visual_no_tools__",
            "--allowed-mcp-server-names=__omalauncher_visual_no_servers__")
    }
    if (agent == EtaConsoleAgent.Codex && accessMode == EtaAccessMode.ReadOnly) {
        return listOf(agent.bin, "app-server",
            "-c", "features.shell_tool=false", "-c", "features.unified_exec=false", "-c", "features.plugins=false",
            "-c", "features.hooks=false", "-c", "features.multi_agent=false", "-c", "mcp_servers={}")
    }
    require(!visualOnly)
    return listOf(agent.bin, if (agent == EtaConsoleAgent.Codex) "app-server" else "--acp")
}
