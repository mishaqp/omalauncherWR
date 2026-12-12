package dev.omalauncher.eta

import androidx.annotation.MainThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@MainThread
internal class EtaConsoleStandby(private val graceMs: Long = 20_000L) {
    private class Entry(val owner: Any, val timer: Job, val discard: () -> Unit)
    private var entry: Entry? = null
    val pending get() = entry != null

    fun hide(scope: CoroutineScope, owner: Any, hasMemory: suspend () -> Boolean, discard: () -> Unit) {
        entry?.let { previous ->
            previous.timer.cancel()
            if (previous.owner !== owner) previous.discard()
        }
        val timer = scope.launch(start = CoroutineStart.LAZY) {
            if (hasMemory()) delay(graceMs)
            if (entry?.timer === coroutineContext[Job]) {
                entry = null
                discard()
            }
        }
        entry = Entry(owner, timer, discard)
        if (!timer.start()) entry = null
    }

    fun show(owner: Any) {
        if (entry?.owner !== owner) return
        entry?.timer?.cancel()
        entry = null
    }
}
