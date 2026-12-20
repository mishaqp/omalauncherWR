package dev.omalauncher.eta

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class EtaArchProgress(val elapsedMs: Long, val bytes: Long)

internal class EtaArchCheck(callId: String, val label: String?) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<EtaArchCheck> {
        private val valid = Regex("arch-[0-9a-f]{24}")
        fun storedId(name: String, id: String?) = id?.takeIf { name == "arch_run" && valid.matches(it) }
    }

    val id = "arch-" + etaRecoveryItemKey(callId)
    private val current = MutableStateFlow<EtaArchProgress?>(null)
    val progress = current.asStateFlow()
    private val summary = AtomicReference<String?>()
    var redact: ((String) -> String)? = null
    private var started = 0L

    fun start() {
        started = System.nanoTime()
        current.value = EtaArchProgress(0, 0)
    }

    fun observe(bytes: Long, ended: Boolean = false) {
        val elapsed = (System.nanoTime() - started) / 1_000_000L
        val last = current.value ?: return
        if (ended || elapsed - last.elapsedMs >= 1000) current.value = EtaArchProgress(elapsed, bytes)
    }

    fun close(exit: Int?, timedOut: Boolean, out: String, err: String) {
        val filter = redact ?: return
        redact = null
        val output = filter(out)
        val errors = filter(err)
        val limit = if (output.isNotBlank() && errors.isNotBlank()) 398 else 800
        summary.set(buildString {
            if (exit != null) appendLine("exitCode = $exit")
            if (timedOut) appendLine("timedOut = true")
            if (output.isNotBlank()) appendLine(output.edges(limit))
            if (errors.isNotBlank()) append("stderr\n").append(errors.edges(limit))
        }.trimEnd().takeIf(String::isNotBlank))
    }

    fun takeSummary(): String? = summary.getAndSet(null)

    private fun String.edges(limit: Int): String {
        if (length <= limit) return this
        val start = length - limit / 2
        return etaTextPrefix(limit / 2) + "\n…\n" + substring(if (this[start].isLowSurrogate()) start + 1 else start)
    }
}

internal class EtaCommandOutput(limit: Int) {
    private val bytes = ByteArray(limit)
    var total = 0L
        private set
    val truncated get() = total > bytes.size
    private val head = bytes.size / 2

    fun append(buffer: ByteArray, count: Int) {
        val offset = minOf(total, bytes.size.toLong()).toInt()
        val free = bytes.size - offset
        val initial = minOf(free, count)
        buffer.copyInto(bytes, offset, 0, initial)
        if (count > initial) {
            val kept = minOf(count - initial, bytes.size - head)
            bytes.copyInto(bytes, head, head + kept, bytes.size)
            buffer.copyInto(bytes, bytes.size - kept, count - kept, count)
        }
        total += count
    }

    fun decode(): Pair<String, Int> {
        if (!truncated) return String(bytes, 0, total.toInt(), Charsets.UTF_8) to total.toInt()
        val left = ByteBuffer.wrap(bytes, 0, head)
        val text = CharBuffer.allocate(bytes.size)
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).decode(left, text, false)
        val first = left.position()
        text.put("\n…\n")
        var cursor = (head + 5).coerceAtMost(bytes.size)
        while (cursor < bytes.size && bytes[cursor].toInt() and 0xc0 == 0x80) cursor++
        val right = ByteBuffer.wrap(bytes, cursor, bytes.size - cursor)
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).decode(right, text, false)
        text.flip()
        return text.toString() to (first + right.position() - cursor)
    }
}
