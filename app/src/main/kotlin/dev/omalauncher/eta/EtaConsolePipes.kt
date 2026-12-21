package dev.omalauncher.eta

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.selects.select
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
private const val PIPE_DRAIN_MS = 250L
private const val PROCESS_EXIT_MS = 1_000L
private const val ERROR_LIMIT = 4096

internal class ConsolePipes(private val process: Process) {
    private data class Frame(val line: String, val turnRequestId: Int?)
    val incoming = Channel<ConsoleInput>(12)
    private val outgoing = Channel<Frame>(ETA_CODEX_PENDING_APPROVAL_LIMIT + 1)
    private val chunks = Channel<ByteArray>(2)
    private val stderr = ByteArrayOutputStream()
    private val workers = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val exited = workers.async { runInterruptible { process.waitFor() } }
    private val errors = workers.launch {
        val data = ByteArray(8192)
        try {
            val stream = process.errorStream
            while (isActive) {
                val count = stream.read(data)
                if (count < 0) break
                if (stderr.size() < ERROR_LIMIT) stderr.write(data, 0, minOf(count, ERROR_LIMIT - stderr.size()))
            }
        } catch (_: IOException) {
            return@launch
        }
    }
    @Volatile private var unhealthy = false
    val canReuse get() = !unhealthy && process.isAlive

    init {
        workers.launch {
            val data = ByteArray(16384)
            try {
                val stream = process.inputStream
                var drainNanos = TimeUnit.MILLISECONDS.toNanos(PIPE_DRAIN_MS)
                while (isActive && drainNanos > 0) {
                    val draining = exited.isCompleted
                    val start = if (draining) System.nanoTime() else 0L
                    val count = stream.read(data)
                    if (count < 0) break
                    if (draining) drainNanos -= System.nanoTime() - start
                    if (count > 0) chunks.send(data.copyOf(count))
                }
            } catch (_: IOException) {
                return@launch
            } finally {
                chunks.close()
            }
        }
        workers.launch {
            try {
                readOutput()
            } catch (e: EtaLocalCodexFailure) {
                unhealthy = true
                incoming.send(ConsoleInput.Fault(e.reason))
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
                        frame.turnRequestId?.let { incoming.send(ConsoleInput.TurnWritten(it)) }
                    }
                }
            } catch (_: IOException) {
                unhealthy = true
                if (awaitExitCode() == null) incoming.send(ConsoleInput.Fault("write_failed"))
            }
        }
    }

    fun write(line: String) = enqueue(line, null)
    fun writeTurn(id: Int, line: String) = enqueue(line, id)

    private fun enqueue(line: String, turnRequestId: Int?) {
        if (line.length > CONSOLE_FRAME_LIMIT || line.toByteArray().size > CONSOLE_FRAME_LIMIT) throw EtaLocalCodexFailure("frame_too_large")
        if (!outgoing.trySend(Frame(line.trimEnd('\r', '\n'), turnRequestId)).isSuccess) throw EtaLocalCodexFailure("write_failed")
    }

    private suspend fun awaitExitCode(): Int? =
        withTimeoutOrNull(PROCESS_EXIT_MS) { exited.await() } ?: try {
            process.exitValue()
        } catch (_: IllegalThreadStateException) {
            null
        }

    private suspend fun readOutput() {
        val line = ByteArrayOutputStream()
        while (true) {
            val data = select<ByteArray?> {
                chunks.onReceiveCatching { it.getOrNull() }
                exited.onAwait { withTimeoutOrNull(PIPE_DRAIN_MS) { chunks.receiveCatching().getOrNull() } }
            } ?: break
            var begin = 0
            for (i in data.indices) {
                if (data[i] == 10.toByte()) {
                    append(line, data, begin, i - begin)
                    sendLine(line)
                    begin = i + 1
                }
            }
            append(line, data, begin, data.size - begin)
        }
        unhealthy = true
        val code = awaitExitCode()
        if (code == null) {
            incoming.send(ConsoleInput.Fault("io_failed"))
            return
        }
        sendLine(line)
        withTimeoutOrNull(PIPE_DRAIN_MS) { errors.join() }
        val hint = stderr.toString(Charsets.UTF_8.name()).lowercase()
        val diagnostic = if ("not logged in" in hint || "authentication required" in hint) "authentication_required" else null
        incoming.send(ConsoleInput.Closed(code, diagnostic))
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
            unhealthy = true
            workers.cancel()
            chunks.cancel()
            incoming.cancel()
            val cleanup = CoroutineScope(Dispatchers.IO).launch {
                for (stream in listOf(process.inputStream, process.errorStream)) {
                    try {
                        stream.close()
                    } catch (_: IOException) {
                        continue
                    }
                }
            }
            withTimeoutOrNull(PIPE_DRAIN_MS) {
                cleanup.join()
                workers.coroutineContext[Job]?.join()
            }
        }
    }
}
