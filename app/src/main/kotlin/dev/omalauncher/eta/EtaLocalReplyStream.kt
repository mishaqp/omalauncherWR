package dev.omalauncher.eta

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class EtaLocalReplyStream(
    private val scope: CoroutineScope,
    private val limit: Int = ETA_CONSOLE_ANSWER_LIMIT,
    private val show: (String) -> Unit,
) {
    private val buffer = StringBuilder()
    private var pending: Job? = null

    val text: String get() = buffer.toString()

    fun append(delta: String) {
        val next = delta.etaTextPrefix((limit - buffer.length).coerceAtLeast(0))
        if (next.isEmpty()) return
        val first = buffer.isEmpty()
        buffer.append(next)
        if (first) show(text)
        else if (pending == null) {
            pending = scope.launch {
                delay(50)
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
