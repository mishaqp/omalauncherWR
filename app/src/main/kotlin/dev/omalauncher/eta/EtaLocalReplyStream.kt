package dev.omalauncher.eta

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun etaReplyPreviewDelay(length: Int): Long = when {
    length < 4_096 -> 50L
    length < 8_192 -> 100L
    length < 16_384 -> 150L
    else -> 200L
}

internal class EtaLocalReplyStream(
    private val scope: CoroutineScope,
    private val limit: Int = ETA_CONSOLE_ANSWER_LIMIT,
    private val show: (String) -> Unit,
) {
    private val buffer = StringBuilder()
    private var pending: Job? = null

    val text: String get() = buffer.toString()

    fun append(delta: String) {
        if (buffer.length >= limit) return
        val next = delta.etaTextPrefix(limit - buffer.length)
        if (next.isEmpty()) return
        val first = buffer.isEmpty()
        buffer.append(next)
        if (first) show(text)
        else if (pending == null) {
            pending = scope.launch {
                delay(etaReplyPreviewDelay(buffer.length))
                pending = null
                show(text)
            }
        }
    }

    fun flush() {
        val update = pending ?: return
        pending = null
        update.cancel()
        show(text)
    }

    fun clear() {
        pending?.cancel()
        pending = null
        buffer.clear()
    }
}
