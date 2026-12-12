package dev.omalauncher.eta

import android.app.ActivityManager
import android.content.Context
import dev.omalauncher.Runtime
import dev.omalauncher.linux.killOwnedGuest
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.selectUnbiased
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class EtaLocalSteerRequest(val receiptId: String, val text: String, val quote: EtaQuote? = null)

internal class EtaLocalCodexFailure(
    val reason: String, val issue: EtaDiagnosticsIssue? = null, val readback: EtaCodexReadback? = null,
) : IOException(reason)
internal class EtaLocalCodexLimit(val reason: String, val partialAnswer: String, val continuation: String? = null) : IOException(reason)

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
    private val turnIdleTimeoutMs: Long = 5 * 60_000L,
    private val compactionTimeoutMs: Long = 120_000L,
    private val warmIdleTimeoutMs: () -> Long = { CODEX_IDLE_MS },
    private val warmMemoryCheckMs: Long = 30_000L,
) {
    constructor(runtime: Runtime, context: Context? = null) : this(
        { runtime.linuxRunning },
        { runtime.proot.process(it).redirectErrorStream(false).start() },
        ::killOwnedGuest,
        warmIdleTimeoutMs = { context?.let(::codexIdleBudgetMs) ?: CODEX_IDLE_MS },
    )

    private data class AgentProcess(val pipes: ConsolePipes, val protocol: EtaConsoleProtocol)
    private data class WarmScope(val conversationId: String, val folder: String)
    private class WarmCodex(val scope: WarmScope, val agent: AgentProcess, val generation: Long, val probeGuestPermissions: Boolean) {
        val protocol = agent.protocol as EtaLocalCodexProtocol
        var initialization: Deferred<Unit>? = null
        var thread: String? = null
        var settings: EtaConsoleSettings? = null
        var expiry: Job? = null
    }

    private val warmLock = Mutex()
    private val warmGeneration = AtomicLong()
    private val warmWorker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idleCodex: WarmCodex? = null
    private var borrowedCodex = false

    suspend fun warm(conversationId: String, cwd: String?, probeGuestPermissions: Boolean = false) {
        val scope = WarmScope(conversationId, cwd ?: EtaWorkspace.HOME)
        val generation = warmGeneration.get()
        withContext(Dispatchers.IO) {
            warmLock.withLock {
                if (!running() || borrowedCodex || generation != warmGeneration.get()) return@withLock
                val budget = warmIdleTimeoutMs()
                if (budget <= 0L) {
                    removeIdle()?.let { closeWarmAgent(it) }
                    return@withLock
                }
                val idle = idleCodex
                if (idle?.scope == scope && idle.generation == generation && idle.agent.pipes.canReuse &&
                    idle.initialization?.isCancelled != true && (idle.thread != null || idle.probeGuestPermissions == probeGuestPermissions)) {
                    keepIdle(idle, budget)
                    return@withLock
                }
                removeIdle()?.let { closeWarmAgent(it) }
                ensureActive()
                if (generation != warmGeneration.get()) return@withLock
                val codex = newWarmCodex(scope, generation, probeGuestPermissions)
                codex.initialization = warmWorker.async { initializeWarmAgent(codex) }
                keepIdle(codex, budget)
            }
        }
    }

    private suspend fun initializeWarmAgent(codex: WarmCodex) {
        safeProtocol { codex.protocol.prepare(codex.probeGuestPermissions) }
        withTimeoutOrNull(startupTimeoutMs) {
            while (!codex.protocol.prepared) {
                when (val input = codex.agent.pipes.incoming.receive()) {
                    is ConsoleInput.Line -> safeProtocol { codex.protocol.read(input.text) }.forEach { event ->
                        if (event is EtaLocalCodexEvent.Failed) throw EtaLocalCodexFailure(event.reason, event.issue)
                    }
                    is ConsoleInput.Fault -> throw EtaLocalCodexFailure(input.reason)
                    is ConsoleInput.Closed -> throw EtaLocalCodexFailure(input.reason(EtaConsoleAgent.Codex, ready = false))
                    else -> throw EtaLocalCodexFailure("protocol_error")
                }
            }
        } ?: throw EtaLocalCodexFailure("startup_timeout")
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
            if (idleCodex?.generation?.let { it < generation } == true) {
                removeIdle()?.let { closeWarmAgent(it) }
            }
        }
    }

    private fun removeIdle(): WarmCodex? {
        val previous = idleCodex
        idleCodex = null
        previous?.expiry?.cancel()
        previous?.expiry = null
        return previous
    }

    private fun keepIdle(codex: WarmCodex, budget: Long = warmIdleTimeoutMs()) {
        codex.expiry?.cancel()
        idleCodex = codex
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
                if (idleCodex !== codex || codex.expiry !== coroutineContext[Job]) return@withLock
                idleCodex = null
                codex.expiry = null
                try {
                    closeWarmAgent(codex)
                } catch (_: EtaLocalCodexFailure) {
                    return@withLock
                }
            }
        }
    }

    private fun newWarmCodex(scope: WarmScope, generation: Long, probeGuestPermissions: Boolean = false) =
        WarmCodex(scope, startAgent(scope.conversationId, scope.folder, EtaConsoleAgent.Codex), generation, probeGuestPermissions)

    private suspend fun closeWarmAgent(codex: WarmCodex, interrupt: Boolean = false) = withContext(NonCancellable) {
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
        ask: suspend (EtaLocalCodexEvent.Approval) -> Map<Int, String>? = { null },
        visualOnly: Boolean = false,
        workshopOnly: Boolean = false,
        retainCodex: Boolean = false,
        catalogue: EtaConsoleCatalogue? = null,
        launcherContext: String? = null,
        onAccepted: (suspend (EtaCodexReadback) -> Unit)? = null,
    ): String {
        val folder = cwd ?: EtaWorkspace.HOME
        if (resume != null && !agent.validThreadId(resume)) throw EtaLocalCodexFailure("resume_failed")
        val caller = currentCoroutineContext().minusKey(Job)
        val noTools = visualOnly || workshopOnly
        val coldRoute = if (resume == null) EtaCodexSessionOpen.ColdStart else EtaCodexSessionOpen.ColdResume
        suspend fun onOpening(route: EtaCodexSessionOpen) {
            withContext(caller) { onEvent(EtaLocalCodexEvent.CodexOpening(route)) }
        }
        suspend fun request(): String {
            if (retainCodex && agent == EtaConsoleAgent.Codex && !noTools) {
                val scope = WarmScope(conversationId, folder)
                return withWarmCodex(scope, warmGeneration.get(), resume, instructions, inheritApprovalOnResume, fullAccess, settings,
                    ::onOpening) { codex, initialReady ->
                    pump(codex.agent.pipes, codex.protocol, caller, { event ->
                        if (event is EtaLocalCodexEvent.Ready) codex.thread = event.threadId
                        onEvent(event)
                    }, approve, ask, agent, steering, false, initialReady, onAccepted) {
                        safeProtocol { codex.protocol.configuredTurn(prompt, attachments, settings, catalogue, launcherContext) }
                    }
                }
            }
            closeWarm()
            return withAgent(conversationId, folder, agent, visualOnly = visualOnly || workshopOnly && agent == EtaConsoleAgent.Qwen,
                workshopOnly = workshopOnly) { pipes, protocol ->
                if (agent == EtaConsoleAgent.Codex && !noTools) onOpening(coldRoute)
                safeProtocol {
                    protocol.open(if (noTools) null else resume, folder, instructions,
                        inheritApprovalOnResume = inheritApprovalOnResume && !noTools, fullAccess = fullAccess && !noTools)
                }
                pump(pipes, protocol, caller, onEvent, approve, ask, agent, steering, noTools, onAccepted = onAccepted) {
                    safeProtocol { configureTurn(protocol, prompt, attachments, settings, catalogue, launcherContext) }
                }
            }
        }
        return try {
            request()
        } catch (failure: EtaLocalCodexFailure) {
            val key = failure.readback ?: throw failure
            val saved = readSavedReply(conversationId, folder, key) ?: throw failure
            onEvent(saved)
            saved.text
        }
    }

    internal suspend fun readSavedReply(
        conversationId: String, folder: String, key: EtaCodexReadback,
    ): EtaLocalCodexEvent.Done? {
        currentCoroutineContext().ensureActive()
        if (!etaLocalCodexThreadIdValid(key.thread) || key.turn.length !in 1..256 || key.turn.any(Char::isISOControl)) return null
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

    private suspend fun withWarmCodex(
        scope: WarmScope,
        generation: Long,
        resume: String?,
        instructions: String,
        inheritApprovalOnResume: Boolean,
        fullAccess: Boolean,
        settings: EtaConsoleSettings,
        onOpening: suspend (EtaCodexSessionOpen) -> Unit,
        operation: suspend (WarmCodex, EtaLocalCodexEvent.Ready?) -> String,
    ): String = withContext(Dispatchers.IO) {
        val restoreFromGuest = resume != null && inheritApprovalOnResume && !fullAccess
        val codex = warmLock.withLock {
            ensureActive()
            if (!running()) throw EtaLocalCodexFailure("linux_stopped")
            if (borrowedCodex) throw EtaLocalCodexFailure("thread_busy")
            val previous = idleCodex
            val compatible = previous?.takeIf {
                it.scope == scope && it.generation == generation && it.agent.pipes.canReuse &&
                    (if (it.thread == null) it.probeGuestPermissions == restoreFromGuest
                     else it.settings == settings && resume != null &&
                         it.protocol.canReuse(resume, scope.folder, instructions, inheritApprovalOnResume, fullAccess))
            }
            val usable = try {
                compatible?.initialization?.await()
                compatible?.takeIf { it.agent.pipes.canReuse && generation == warmGeneration.get() }
            } catch (_: EtaLocalCodexFailure) {
                null
            }
            removeIdle()
            val selected = usable ?: run {
                previous?.let { closeWarmAgent(it) }
                ensureActive()
                newWarmCodex(scope, generation)
            }
            borrowedCodex = true
            selected
        }
        var reusable = false
        try {
            onOpening(when {
                codex.thread != null -> EtaCodexSessionOpen.ReusedThread
                codex.initialization != null -> EtaCodexSessionOpen.Prewarmed
                resume != null -> EtaCodexSessionOpen.ColdResume
                else -> EtaCodexSessionOpen.ColdStart
            })
            val initialReady = safeProtocol {
                if (codex.thread != null) codex.protocol.reopen(checkNotNull(resume))
                else {
                    codex.protocol.open(resume, scope.folder, instructions, inheritApprovalOnResume, fullAccess)
                    null
                }
            }
            val result = operation(codex, initialReady)
            ensureActive()
            codex.settings = settings
            reusable = result.isNotBlank() && codex.thread?.let { thread ->
                codex.protocol.canReuse(thread, scope.folder, instructions, inheritApprovalOnResume, fullAccess)
            } == true
            result
        } finally {
            withContext(NonCancellable) {
                warmLock.withLock {
                    borrowedCodex = false
                    if (reusable && generation == warmGeneration.get() && running() && codex.agent.pipes.canReuse) keepIdle(codex)
                    else closeWarmAgent(codex, interrupt = !reusable)
                }
            }
        }
    }

    private fun configureTurn(
        protocol: EtaConsoleProtocol, prompt: String, attachments: List<EtaAttachment>,
        settings: EtaConsoleSettings, catalogue: EtaConsoleCatalogue?, launcherContext: String?,
    ) {
        if (protocol is EtaLocalCodexProtocol) protocol.configuredTurn(prompt, attachments, settings, catalogue, launcherContext)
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
        operation: suspend (ConsolePipes, EtaConsoleProtocol) -> T,
    ): T {
        return withContext(Dispatchers.IO) {
            ensureActive()
            val process = startAgent(conversationId, folder, agent, visualOnly, workshopOnly)
            var completed = false
            try {
                operation(process.pipes, process.protocol).also { completed = true }
            } finally {
                closeAgent(process, interrupt = !completed)
            }
        }
    }

    private fun startAgent(
        conversationId: String, folder: String, agent: EtaConsoleAgent,
        visualOnly: Boolean = false, workshopOnly: Boolean = false,
    ): AgentProcess {
        if (!EtaWorkspace.valid(folder)) throw EtaLocalCodexFailure("workspace_missing")
        if (conversationId != "legacy" && !EtaConsoleAgent.Codex.validThreadId(conversationId)) throw EtaLocalCodexFailure("invalid_conversation")
        if (!running()) throw EtaLocalCodexFailure("linux_stopped")
        val script = etaLockedAgentCommand(conversationId, folder, agent, etaConsoleArguments(agent, visualOnly))
        val process = try {
            start(script)
        } catch (_: IOException) {
            throw EtaLocalCodexFailure(if (running()) "launch_failed" else "linux_stopped")
        }
        val pipes = ConsolePipes(process)
        val protocol = when (agent) {
            EtaConsoleAgent.Codex -> EtaLocalCodexProtocol(workshopOnly, pipes::writeTurn, pipes::write)
            EtaConsoleAgent.Qwen -> EtaQwenProtocol(pipes::write)
        }
        return AgentProcess(pipes, protocol)
    }

    private suspend fun closeAgent(process: AgentProcess, interrupt: Boolean) = withContext(NonCancellable) {
        if (interrupt) runCatching { process.protocol.interrupt() }
        process.pipes.close(stop)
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
        initialReady: EtaLocalCodexEvent.Ready? = null,
        onAccepted: (suspend (EtaCodexReadback) -> Unit)? = null,
        startTurn: () -> Unit,
    ): String = coroutineScope {
        val awaitingApproval = linkedMapOf<String, EtaLocalCodexEvent.Approval>()
        val approvalToken = Any()
        var responder: Job? = null
        var visibleApproval: String? = null
        suspend fun showNextApproval() {
            val question = awaitingApproval.values.firstOrNull()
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
                    if (question.question != null) ConsoleInput.QuestionAnswer(approvalToken, question.id, question.question, null)
                    else ConsoleInput.Answer(approvalToken, question.id, false)
                }
                pipes.incoming.send(choice)
            }
        }
        val started = System.nanoTime()
        var ready = false
        var control = steering
        var pendingReceipt: String? = null
        var lastServerInput = started
        suspend fun disconnected(reason: String): EtaLocalCodexFailure {
            val key = if (!visualOnly && pendingReceipt == null && awaitingApproval.isEmpty() &&
                reason in setOf("process_exited", "io_failed", "write_failed")) {
                (protocol as? EtaLocalCodexProtocol)?.interruptedTurn()
            } else null
            if (key != null) withContext(caller) { onEvent(EtaLocalCodexEvent.CheckingReply) }
            return EtaLocalCodexFailure(reason, readback = key)
        }
        fun startReady() {
            if (ready) throw EtaLocalCodexFailure("protocol_error")
            ready = true
            ensureActive()
            startTurn()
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
            if (initialReady != null) {
                withContext(caller) { onEvent(initialReady) }
                startReady()
            }
            var result: String? = null
            while (result == null) {
                ensureActive()
                val timeout = when {
                    !ready -> startupTimeoutMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                    awaitingApproval.isNotEmpty() -> null
                    else -> turnIdleTimeoutMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastServerInput)
                }
                val input = if (timeout == null) receive() else {
                    withTimeoutOrNull(timeout) { receive() }
                        ?: throw EtaLocalCodexFailure(if (ready) "turn_timeout" else "startup_timeout")
                }
                when (input) {
                    ConsoleInput.SteeringClosed -> control = null
                    is ConsoleInput.TurnWritten -> (protocol as? EtaLocalCodexProtocol)?.turnWritten(input.id)?.let { event ->
                        withContext(caller) { onEvent(event) }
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
                        val events = safeProtocol { protocol.read(input.text) }
                        if (protocol is EtaLocalCodexProtocol && awaitingApproval.isNotEmpty()) {
                            awaitingApproval.keys.removeAll { !protocol.isPendingApproval(it) }
                        }
                        for (event in events) {
                            if (event is EtaLocalCodexEvent.SteerResult && event.receiptId == pendingReceipt) pendingReceipt = null
                            if (visualOnly && (event is EtaLocalCodexEvent.Approval || event is EtaLocalCodexEvent.Activity && event.kind != "retry")) {
                                throw EtaLocalCodexFailure("visual_tool_requested")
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
                if (input is ConsoleInput.Line || input is ConsoleInput.Answer || input is ConsoleInput.QuestionAnswer) lastServerInput = System.nanoTime()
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

internal fun etaConsoleArguments(agent: EtaConsoleAgent, visualOnly: Boolean): List<String> {
    if (visualOnly) {
        require(agent == EtaConsoleAgent.Qwen)
        return listOf(agent.bin, "--acp", "--core-tools=__omalauncher_visual_no_tools__",
            "--allowed-mcp-server-names=__omalauncher_visual_no_servers__")
    }
    return listOf(agent.bin, if (agent == EtaConsoleAgent.Codex) "app-server" else "--acp")
}

private sealed interface ConsoleInput {
    class Steer(val request: EtaLocalSteerRequest) : ConsoleInput
    data object SteeringClosed : ConsoleInput
    class TurnWritten(val id: Int) : ConsoleInput
    class Line(val text: String) : ConsoleInput
    class Answer(val token: Any, val id: String, val allow: Boolean) : ConsoleInput
    class QuestionAnswer(val token: Any, val id: String, val question: EtaQuestionnaire, val answers: Map<Int, String>?) : ConsoleInput
    class Fault(val reason: String) : ConsoleInput
    class Closed(val code: Int, val diagnostic: String?) : ConsoleInput {
        fun reason(agent: EtaConsoleAgent, ready: Boolean): String = when {
            ready -> diagnostic ?: "process_exited"
            code == 127 -> agent.bin + "_missing"
            code == 75 -> "thread_busy"
            code == 72 -> "workspace_missing"
            code == 73 -> "lock_unavailable"
            else -> diagnostic ?: "process_exited"
        }
    }
}

private const val CONSOLE_FRAME_LIMIT = 2 * 1024 * 1024
private const val CONSOLE_POLL_MS = 12L

internal suspend fun etaWaitForConsoleOutput(writes: ReceiveChannel<Unit>, idleDelayMs: Long): Long =
    if (withTimeoutOrNull(idleDelayMs) { writes.receive() } != null) CONSOLE_POLL_MS
    else minOf(idleDelayMs * 2, 400L)

private class ConsolePipes(private val process: Process) {
    private data class Frame(val line: String, val turnRequestId: Int?)
    val incoming = Channel<ConsoleInput>(12)
    private val outgoing = Channel<Frame>(ETA_CODEX_PENDING_APPROVAL_LIMIT + 1)
    private val writes = Channel<Unit>(Channel.CONFLATED)
    private val workers = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var unhealthy = false
    val canReuse get() = !unhealthy && process.isAlive

    init {
        workers.launch {
            try {
                readOutput()
            } catch (e: EtaLocalCodexFailure) {
                unhealthy = true
                incoming.send(ConsoleInput.Fault(e.reason))
            } catch (_: IOException) {
                unhealthy = true
                incoming.send(failedPipe())
            } finally {
                unhealthy = true
            }
        }
        workers.launch {
            try {
                process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    for (frame in outgoing) {
                        writer.write(frame.line)
                        writer.write("\n")
                        writer.flush()
                        writes.trySend(Unit)
                        frame.turnRequestId?.let { incoming.send(ConsoleInput.TurnWritten(it)) }
                    }
                }
            } catch (_: IOException) {
                unhealthy = true
                if (!process.waitFor(250, TimeUnit.MILLISECONDS)) incoming.send(ConsoleInput.Fault("write_failed"))
            }
        }
    }

    fun write(line: String) = enqueue(line, null)
    fun writeTurn(id: Int, line: String) = enqueue(line, id)

    private fun enqueue(line: String, turnRequestId: Int?) {
        if (line.length > CONSOLE_FRAME_LIMIT || line.toByteArray().size > CONSOLE_FRAME_LIMIT) throw EtaLocalCodexFailure("frame_too_large")
        if (!outgoing.trySend(Frame(line.trimEnd('\r', '\n'), turnRequestId)).isSuccess) throw EtaLocalCodexFailure("write_failed")
    }

    private fun failedPipe(): ConsoleInput = if (process.waitFor(250, TimeUnit.MILLISECONDS)) {
        ConsoleInput.Closed(process.exitValue(), null)
    } else ConsoleInput.Fault("io_failed")

    private suspend fun readOutput() {
        val data = ByteArray(16384)
        val stderr = ByteArrayOutputStream()
        val line = ByteArrayOutputStream()
        var idleDelay = CONSOLE_POLL_MS
        while (currentCoroutineContext().isActive) {
            val exited = !process.isAlive
            val out = readAvailable(process.inputStream, data)
            if (out > 0) {
                var begin = 0
                for (i in 0 until out) {
                    if (data[i] == 10.toByte()) {
                        append(line, data, begin, i - begin)
                        sendLine(line)
                        begin = i + 1
                    }
                }
                append(line, data, begin, out - begin)
            }
            val err = readAvailable(process.errorStream, data)
            if (err > 0) stderr.write(data, 0, minOf(err, 4096 - stderr.size()))
            if (out == 0 && err == 0) {
                if (exited) {
                    sendLine(line)
                    val hint = stderr.toString(Charsets.UTF_8.name()).lowercase()
                    val diagnostic = when {
                        "not logged in" in hint || "authentication required" in hint -> "authentication_required"
                        else -> null
                    }
                    incoming.send(ConsoleInput.Closed(process.exitValue(), diagnostic))
                    return
                }
                idleDelay = etaWaitForConsoleOutput(writes, idleDelay)
            } else {
                idleDelay = CONSOLE_POLL_MS
            }
        }
    }

    private fun readAvailable(input: InputStream, data: ByteArray): Int {
        val size = minOf(data.size, input.available())
        return if (size == 0) 0 else input.read(data, 0, size).coerceAtLeast(0)
    }

    private fun append(line: ByteArrayOutputStream, bytes: ByteArray, offset: Int, size: Int) {
        if (size > CONSOLE_FRAME_LIMIT - line.size()) throw EtaLocalCodexFailure("frame_too_large")
        line.write(bytes, offset, size)
    }

    private suspend fun sendLine(line: ByteArrayOutputStream) {
        if (line.size() == 0) return
        val text = try {
            line.toByteArray().decodeToString(throwOnInvalidSequence = true).trimEnd('\r')
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw EtaLocalCodexFailure("invalid_frame")
        }
        line.reset()
        if (text.isNotBlank()) incoming.send(ConsoleInput.Line(text))
    }

    suspend fun close(stop: (Process) -> Unit) {
        outgoing.close()
        try {
            if (!process.waitFor(650, TimeUnit.MILLISECONDS)) {
                stop(process)
                if (!process.waitFor(3, TimeUnit.SECONDS)) throw EtaLocalCodexFailure("stop_unconfirmed")
            }
        } finally {
            workers.cancel()
            incoming.cancel()
            if (!process.isAlive) {
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
            }
            if (withTimeoutOrNull(1_500) { workers.coroutineContext[Job]?.join(); true } != true) throw EtaLocalCodexFailure("stop_unconfirmed")
        }
    }
}
