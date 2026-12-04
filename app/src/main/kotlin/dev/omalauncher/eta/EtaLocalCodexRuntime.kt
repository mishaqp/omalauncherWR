package dev.omalauncher.eta

import dev.omalauncher.Runtime
import dev.omalauncher.linux.killOwnedGuest
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.selectUnbiased
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class EtaLocalSteerRequest(val receiptId: String, val text: String)

internal class EtaLocalCodexFailure(val reason: String) : IOException(reason)

internal class EtaLocalCodexRuntime(
    private val running: () -> Boolean,
    private val start: (String) -> Process,
    private val stop: (Process) -> Unit,
    private val startupTimeoutMs: Long = 75_000,
    private val turnIdleTimeoutMs: Long = 5 * 60_000L,
) {
    constructor(runtime: Runtime) : this(
        { runtime.linuxRunning },
        { runtime.proot.process(it).redirectErrorStream(false).start() },
        ::killOwnedGuest,
    )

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
    ): String {
        val folder = cwd ?: EtaWorkspace.HOME
        if (!EtaWorkspace.valid(folder)) throw EtaLocalCodexFailure("workspace_missing")
        if (conversationId != "legacy" && !EtaConsoleAgent.Codex.validThreadId(conversationId)) throw EtaLocalCodexFailure("invalid_conversation")
        if (resume != null && !agent.validThreadId(resume)) throw EtaLocalCodexFailure("resume_failed")
        val script = etaLockedCodexCommand(conversationId, folder, listOf("codex", "app-server"))
        val caller = currentCoroutineContext().minusKey(Job)
        return withContext(Dispatchers.IO) {
            ensureActive()
            if (!running()) throw EtaLocalCodexFailure("linux_stopped")
            val process = try {
                start(script)
            } catch (_: IOException) {
                throw EtaLocalCodexFailure(if (running()) "launch_failed" else "linux_stopped")
            }
            val pipes = ConsolePipes(process)
            val protocol = EtaLocalCodexProtocol(pipes::write)
            var completed = false
            try {
                safeProtocol {
                    protocol.open(resume, folder, instructions, inheritApprovalOnResume = inheritApprovalOnResume, fullAccess = fullAccess)
                }
                pump(pipes, protocol, caller, onEvent, approve, agent, steering) {
                    safeProtocol { protocol.turn(prompt, attachments, model, effort) }
                }.also { completed = true }
            } finally {
                withContext(NonCancellable) {
                    if (!completed) runCatching { protocol.interrupt() }
                    pipes.close(stop)
                }
            }
        }
    }

    private suspend fun pump(
        pipes: ConsolePipes,
        protocol: EtaConsoleProtocol,
        caller: CoroutineContext,
        onEvent: suspend (EtaLocalCodexEvent) -> Unit,
        approve: suspend (EtaLocalCodexEvent.Approval) -> Boolean,
        agent: EtaConsoleAgent,
        steering: ReceiveChannel<EtaLocalSteerRequest>?,
        startTurn: () -> Unit,
    ): String = coroutineScope {
        val approvals = Channel<EtaLocalCodexEvent.Approval>(4)
        val responder = launch(caller) {
            for (question in approvals) {
                val allow = try {
                    approve(question)
                } catch (_: CancellationException) {
                    ensureActive()
                    false
                }
                pipes.incoming.send(ConsoleInput.Answer(question.id, allow))
            }
        }
        val started = System.nanoTime()
        val awaitingApproval = mutableSetOf<String>()
        var ready = false
        var control = steering
        var pendingReceipt: String? = null
        var lastServerInput = started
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
                    is ConsoleInput.Steer -> {
                        val request = input.request
                        if (pendingReceipt == request.receiptId) continue
                        if (safeProtocol { protocol.steer(receiptId = request.receiptId, text = request.text) }) {
                            pendingReceipt = request.receiptId
                        } else {
                            withContext(caller) { onEvent(EtaLocalCodexEvent.SteerResult(request.receiptId, false)) }
                        }
                    }
                    is ConsoleInput.Answer -> {
                        awaitingApproval.remove(input.id)
                        safeProtocol { protocol.answer(input.id, input.allow) }
                    }
                    is ConsoleInput.Closed -> throw EtaLocalCodexFailure(input.reason(agent, ready))
                    is ConsoleInput.Fault -> throw EtaLocalCodexFailure(input.reason)
                    is ConsoleInput.Line -> for (event in safeProtocol { protocol.read(input.text) }) {
                        if (event is EtaLocalCodexEvent.SteerResult && event.receiptId == pendingReceipt) pendingReceipt = null
                        withContext(caller) { onEvent(event) }
                        when (event) {
                            is EtaLocalCodexEvent.Ready -> {
                                if (ready) throw EtaLocalCodexFailure("protocol_error")
                                ready = true
                                ensureActive()
                                startTurn()
                            }
                            is EtaLocalCodexEvent.Approval -> {
                                if (!approvals.trySend(event).isSuccess) throw EtaLocalCodexFailure("approval_overflow")
                                awaitingApproval.add(event.id)
                            }
                            is EtaLocalCodexEvent.Done -> result = event.text
                            is EtaLocalCodexEvent.Failed -> throw EtaLocalCodexFailure(event.reason)
                            EtaLocalCodexEvent.Interrupted -> throw CancellationException("Local console turn interrupted")
                            else -> Unit
                        }
                    }
                }
                if (input is ConsoleInput.Line || input is ConsoleInput.Answer) lastServerInput = System.nanoTime()
            }
            result
        } finally {
            approvals.cancel()
            responder.cancel()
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

private sealed interface ConsoleInput {
    class Steer(val request: EtaLocalSteerRequest) : ConsoleInput
    data object SteeringClosed : ConsoleInput
    class Line(val text: String) : ConsoleInput
    class Answer(val id: String, val allow: Boolean) : ConsoleInput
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

private class ConsolePipes(private val process: Process) {
    val incoming = Channel<ConsoleInput>(12)
    private val outgoing = Channel<String>(12)
    private val workers = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        workers.launch {
            try {
                readOutput()
            } catch (e: EtaLocalCodexFailure) {
                incoming.send(ConsoleInput.Fault(e.reason))
            } catch (_: IOException) {
                incoming.send(failedPipe())
            }
        }
        workers.launch {
            try {
                process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    for (line in outgoing) {
                        writer.write(line)
                        writer.write("\n")
                        writer.flush()
                    }
                }
            } catch (_: IOException) {
                if (!process.waitFor(250, TimeUnit.MILLISECONDS)) incoming.send(ConsoleInput.Fault("write_failed"))
            }
        }
    }

    fun write(line: String) {
        if (line.length > CONSOLE_FRAME_LIMIT || line.toByteArray().size > CONSOLE_FRAME_LIMIT) throw EtaLocalCodexFailure("frame_too_large")
        if (!outgoing.trySend(line.trimEnd('\r', '\n')).isSuccess) throw EtaLocalCodexFailure("write_failed")
    }

    private fun failedPipe(): ConsoleInput = if (process.waitFor(250, TimeUnit.MILLISECONDS)) {
        ConsoleInput.Closed(process.exitValue(), null)
    } else ConsoleInput.Fault("io_failed")

    private suspend fun readOutput() {
        val data = ByteArray(16384)
        val stderr = ByteArrayOutputStream()
        val line = ByteArrayOutputStream()
        var idleDelay = 12L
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
                delay(idleDelay)
                idleDelay = minOf(idleDelay * 2, 400L)
            } else {
                idleDelay = 12L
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
