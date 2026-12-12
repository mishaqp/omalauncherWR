package dev.omalauncher.eta

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface ConsoleInput {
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

internal class ConsolePipes(private val process: Process) {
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
