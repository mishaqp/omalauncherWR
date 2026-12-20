package dev.omalauncher.eta

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import java.util.UUID

internal enum class EtaRunOutcome { Completed, Failed, Stopped, Paused, NeedsInput }

internal enum class EtaRunStopCause { UserStop, PromotionFailed, ServiceEnded }

internal class EtaRunLease(
    private val started: Deferred<Boolean>,
    private val updateWaiting: (Boolean) -> Unit,
    private val updateQueue: (Boolean) -> Unit = {},
    private val updateControl: (EtaControlPhase, Boolean, (() -> Unit)?) -> Unit = { _, _, _ -> },
    private val release: (EtaRunOutcome) -> Unit,
) {
    suspend fun awaitStarted(): Boolean = started.await()
    fun setWaitingForUser(waiting: Boolean) = updateWaiting(waiting)
    fun setQueued(queued: Boolean) = updateQueue(queued)
    fun setControl(phase: EtaControlPhase, manual: Boolean, action: (() -> Unit)?) = updateControl(phase, manual, action)
    fun finish(outcome: EtaRunOutcome) = release(outcome)
}

internal class EtaRunRegistry {
    class Run(
        val id: String,
        val entry: EtaLaunchContext,
        val conversationId: String,
        var onStop: ((EtaRunStopCause) -> Unit)?,
        val workshop: Boolean = false,
        var waitingForUser: Boolean = false,
        var queued: Boolean = false,
        var phase: EtaControlPhase? = null,
        var manual: Boolean = false,
        var actionId: String? = null,
        var callback: (() -> Unit)? = null,
    ) {
        fun renew() {
            actionId = if (!waitingForUser && !queued && onStop != null && callback != null) UUID.randomUUID().toString() else null
        }
    }

    private val active = linkedMapOf<String, Run>()
    private val awaitingStart = mutableMapOf<String, CompletableDeferred<Boolean>>()

    val latest: Run? get() = active.values.lastOrNull()
    val foreground: Run? get() = active.values.lastOrNull { it.onStop != null && it.phase == EtaControlPhase.Manual }
        ?: active.values.lastOrNull { it.onStop != null && !it.isWaiting && !it.queued }
        ?: active.values.lastOrNull { it.onStop != null && it.isWaiting }
        ?: active.values.lastOrNull { it.onStop != null } ?: latest
    val waiting: List<Run> get() = active.values.filter { it.isWaiting }
    val canStop get() = active.isEmpty() && awaitingStart.isEmpty()

    private val Run.isWaiting get() = waitingForUser && id !in awaitingStart

    fun begin(id: String, entry: EtaLaunchContext, conversationId: String, workshop: Boolean = false, onStop: (EtaRunStopCause) -> Unit): Deferred<Boolean> {
        check(id !in active && id !in awaitingStart)
        active[id] = Run(id, entry, conversationId, onStop, workshop)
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
        it.callback = null
        it.renew()
        awaitingStart[id]?.complete(false)
    }

    fun setWaitingForUser(id: String, waiting: Boolean): Boolean {
        val run = active[id] ?: return false
        if (run.onStop == null || run.waitingForUser == waiting) return false
        run.waitingForUser = waiting
        run.renew()
        return true
    }

    fun setQueued(id: String, queued: Boolean): Boolean {
        val run = active[id] ?: return false
        if (run.onStop == null || run.queued == queued) return false
        run.queued = queued
        run.renew()
        return true
    }

    fun setControl(id: String, phase: EtaControlPhase, manual: Boolean, callback: (() -> Unit)?): Boolean {
        val run = active[id] ?: return false
        if (run.onStop == null || run.phase == EtaControlPhase.Finished) return false
        run.phase = phase
        run.manual = manual
        run.callback = callback.takeIf { phase == EtaControlPhase.Active || phase == EtaControlPhase.Manual || phase == EtaControlPhase.Paused }
        run.renew()
        return true
    }

    fun act(id: String, token: String): Boolean {
        val run = active[id]?.takeIf { it.actionId == token && it.onStop != null && !it.queued && !it.waitingForUser } ?: return false
        val callback = run.callback ?: return false
        run.actionId = null
        callback()
        return true
    }

    fun stop(id: String) = interrupt(id, EtaRunStopCause.UserStop)

    private fun interrupt(id: String, cause: EtaRunStopCause) {
        val run = active[id] ?: return
        val callback = run.onStop ?: return
        run.onStop = null
        run.callback = null
        run.renew()
        run.waitingForUser = false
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

internal class EtaWaitingNotifications {
    private val posted = mutableSetOf<String>()

    fun refresh(waiting: List<EtaRunRegistry.Run>, post: (EtaRunRegistry.Run) -> Boolean, cancel: (String) -> Unit) {
        val wanted = waiting.mapTo(hashSetOf()) { it.id }
        for (id in posted - wanted) {
            cancel(id)
            posted -= id
        }
        for (run in waiting) {
            if (run.id !in posted && post(run)) posted += run.id
        }
    }

    fun clear(cancel: (String) -> Unit) = refresh(emptyList(), { false }, cancel)
}
