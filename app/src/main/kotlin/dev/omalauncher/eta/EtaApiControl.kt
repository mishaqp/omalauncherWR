package dev.omalauncher.eta

import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class EtaControlPhase { Active, Pausing, Paused, TakingOver, Manual, Finished }

@MainThread
internal class EtaApiControl(
    private val onState: (EtaControlPhase) -> Unit = {},
    private val onPark: (Boolean) -> Unit = {},
    private val awaitSlot: suspend () -> Unit = {},
    val onReturn: suspend () -> String? = { null },
    val manualAvailable: Boolean = true,
    val onPlan: (EtaTurnPlan) -> Unit = {},
    val onTokens: (Long) -> Unit = {},
    val onBreakdown: (EtaTokenBreakdown) -> Unit = {},
    val continuity: EtaContinuity? = null,
    private val onDeferred: suspend (Long?) -> Unit = {},
    private val projectInputsChanged: suspend () -> Boolean = { false },
    private val recipientCurrent: suspend () -> Boolean = { true },
) {
    var phase by mutableStateOf(EtaControlPhase.Active)
        private set
    var reviewProgress by mutableStateOf<EtaReviewProgress?>(null)
    private var provider: Job? = null
    private var gate: CompletableDeferred<Unit>? = null
    private var inTool = false
    private var joining = false
    private var parked = false
    private var backingOff = false
    private val intervened = CompletableDeferred<Unit>()
    var pending by mutableStateOf<EtaLocalSteerRequest?>(null)
        private set
    var refresh = false
        private set
    val canResume get() = phase == EtaControlPhase.Paused || phase == EtaControlPhase.Manual
    val blocked get() = phase != EtaControlPhase.Active || redirected
    private var verifyInputs = false
    private var staleInputs = false
    val redirected get() = pending != null || refresh || staleInputs

    private fun change(next: EtaControlPhase) {
        if (phase == next) return
        phase = next
        updateSlot()
        onState(next)
    }

    private fun updateSlot() {
        val wait = canResume || backingOff
        if (wait == parked || phase == EtaControlPhase.Finished) return
        parked = wait
        joining = !wait
        onPark(wait)
    }

    suspend fun retryAfter(delay: Long, rejected: Boolean = false): Boolean {
        val policy = continuity ?: return false
        if (!policy.enabled()) return false
        backingOff = true
        updateSlot()
        try {
            val ready = if (!rejected || intervened.isCompleted) policy.waitForRetry(delay) else coroutineScope {
                val wait = async { policy.waitForRetry(delay) }
                try {
                    onDeferred(delay)
                    select {
                        wait.onJoin { }
                        intervened.onAwait { }
                    }
                } finally {
                    withContext(NonCancellable) { onDeferred(null) }
                }
                wait.await()
            }
            if (!ready) return false
        } finally {
            backingOff = false
            updateSlot()
        }
        verifyInputs = true
        awaitActive()
        if (redirected) throw CancellationException("Provider request superseded")
        return policy.enabled()
    }

    suspend fun awaitProvider() {
        while (true) {
            awaitActive()
            if (redirected) throw CancellationException("Provider request superseded")
            verifyRecipient()
            currentCoroutineContext().ensureActive()
            val policy = continuity ?: return
            if (!policy.enabled() || policy.networkReady()) return
            if (!retryAfter(0L)) throw CancellationException("Network wait cancelled")
        }
    }

    fun steer(request: EtaLocalSteerRequest): Boolean {
        if (phase == EtaControlPhase.Finished || pending != null || request.text.isBlank() || !request.text.etaPromptFits()) return false
        intervened.complete(Unit)
        pending = request
        provider?.cancel()
        return true
    }

    fun pause(manual: Boolean = false): Boolean {
        if (phase != EtaControlPhase.Active || manual && !manualAvailable) return false
        intervened.complete(Unit)
        gate = CompletableDeferred()
        change(when {
            manual && inTool -> EtaControlPhase.TakingOver
            manual -> EtaControlPhase.Manual
            inTool -> EtaControlPhase.Pausing
            else -> EtaControlPhase.Paused
        })
        if (manual) {
            refresh = true
            provider?.cancel()
        }
        return true
    }

    fun resume(): Boolean {
        if (!canResume) return false
        val release = gate ?: return false
        gate = null
        verifyInputs = true
        change(EtaControlPhase.Active)
        release.complete(Unit)
        return true
    }

    suspend fun awaitActive() {
        while (true) {
            currentCoroutineContext().ensureActive()
            val wait = gate
            if (wait != null) {
                wait.await()
                continue
            }
            if (joining) {
                awaitSlot()
                joining = false
            }
            if (gate != null) continue
            if (verifyInputs) {
                verifyInputs = false
                if (projectInputsChanged()) staleInputs = true
                continue
            }
            return
        }
    }

    suspend fun verifyRecipient() {
        if (!recipientCurrent()) throw CancellationException("Recipient changed")
    }

    suspend fun <T> tool(block: suspend () -> T): T {
        verifyRecipient()
        inTool = true
        try {
            return block()
        } finally {
            inTool = false
            if (phase == EtaControlPhase.Pausing) change(EtaControlPhase.Paused)
            if (phase == EtaControlPhase.TakingOver) change(EtaControlPhase.Manual)
        }
    }

    suspend fun <T : Any> request(block: suspend () -> T): T? = coroutineScope {
        awaitActive()
        if (redirected) return@coroutineScope null
        val request = async(start = CoroutineStart.LAZY) {
            awaitProvider()
            block()
        }
        provider = request
        try {
            request.await()
        } catch (stop: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (!redirected) throw stop
            null
        } finally {
            provider = null
        }
    }

    fun takeStaleInputs(): Boolean = staleInputs.also { staleInputs = false }

    fun takeRefresh(): Boolean = refresh.also { refresh = false }

    fun accepted(request: EtaLocalSteerRequest) {
        if (pending === request) pending = null
    }

    var uncertainOutcome = false
        private set

    fun finish(uncertain: Boolean = false) {
        if (uncertain) uncertainOutcome = true
        provider?.cancel()
        gate?.cancel()
        gate = null
        change(EtaControlPhase.Finished)
    }
}
