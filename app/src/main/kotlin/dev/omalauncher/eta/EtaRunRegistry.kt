package dev.omalauncher.eta

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred

internal enum class EtaRunOutcome { Completed, Failed, Stopped, Paused }

internal enum class EtaRunStopCause { UserStop, PromotionFailed, ServiceEnded }

internal class EtaRunLease(private val started: Deferred<Boolean>, private val release: (EtaRunOutcome) -> Unit) {
    suspend fun awaitStarted(): Boolean = started.await()
    fun finish(outcome: EtaRunOutcome) = release(outcome)
}

internal class EtaRunRegistry {
    class Run(
        val id: String,
        val entry: EtaLaunchContext,
        val conversationId: String,
        var onStop: ((EtaRunStopCause) -> Unit)?,
    )

    private val active = linkedMapOf<String, Run>()
    private val awaitingStart = mutableMapOf<String, CompletableDeferred<Boolean>>()

    val latest: Run? get() = active.values.lastOrNull()
    val canStop get() = active.isEmpty() && awaitingStart.isEmpty()

    fun begin(id: String, entry: EtaLaunchContext, conversationId: String, onStop: (EtaRunStopCause) -> Unit): Deferred<Boolean> {
        check(id !in active && id !in awaitingStart)
        active[id] = Run(id, entry, conversationId, onStop)
        return CompletableDeferred<Boolean>().also { awaitingStart[id] = it }
    }

    fun delivered(id: String) {
        awaitingStart.remove(id)?.complete(active[id]?.onStop != null)
    }

    fun promotionRefused(id: String) {
        val started = awaitingStart.remove(id) ?: return
        try {
            interrupt(id, EtaRunStopCause.PromotionFailed)
        } finally {
            started.complete(false)
        }
    }

    fun reject(id: String) {
        val started = awaitingStart.remove(id)
        finish(id)
        started?.complete(false)
    }

    fun finish(id: String): Run? = active.remove(id)?.also {
        it.onStop = null
        awaitingStart[id]?.complete(false)
    }

    fun stop(id: String) = interrupt(id, EtaRunStopCause.UserStop)

    private fun interrupt(id: String, cause: EtaRunStopCause) {
        val run = active[id] ?: return
        val callback = run.onStop ?: return
        run.onStop = null
        try {
            callback(cause)
        } finally {
            awaitingStart[id]?.complete(false)
        }
    }

    fun stopDelivered() {
        (active.keys - awaitingStart.keys).forEach { interrupt(it, EtaRunStopCause.ServiceEnded) }
    }
}
