package dev.omalauncher.eta

internal enum class EtaRunOutcome { Completed, Failed, Stopped, Paused }

internal class EtaRunLease(private val release: (EtaRunOutcome) -> Unit) {
    fun finish(outcome: EtaRunOutcome) = release(outcome)
}

internal class EtaRunRegistry {
    class Run(
        val id: String,
        val entry: EtaLaunchContext,
        val conversationId: String,
        var onStop: (() -> Unit)?,
    )

    private val active = linkedMapOf<String, Run>()
    private val awaitingStart = mutableSetOf<String>()

    val latest: Run? get() = active.values.lastOrNull()
    val canStop get() = active.isEmpty() && awaitingStart.isEmpty()

    fun begin(id: String, entry: EtaLaunchContext, conversationId: String, onStop: () -> Unit) {
        check(id !in active && id !in awaitingStart)
        active[id] = Run(id, entry, conversationId, onStop)
        awaitingStart.add(id)
    }

    fun delivered(id: String) {
        awaitingStart.remove(id)
    }

    fun promotionRefused(id: String) {
        delivered(id)
        stop(id)
    }

    fun reject(id: String) {
        delivered(id)
        finish(id)
    }

    fun finish(id: String): Run? = active.remove(id)?.also { it.onStop = null }

    fun stop(id: String) {
        val run = active[id] ?: return
        val callback = run.onStop ?: return
        run.onStop = null
        callback()
    }

    fun stopDelivered() {
        (active.keys - awaitingStart).forEach(::stop)
    }
}
