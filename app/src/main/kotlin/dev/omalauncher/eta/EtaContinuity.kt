package dev.omalauncher.eta

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

internal fun etaRetryDelay(attempt: Int) = (2_000L shl attempt.coerceIn(0, 6)).coerceAtMost(120_000L)

internal class EtaContinuity(
    val enabled: () -> Boolean,
    val waitForRetry: suspend (Long) -> Boolean,
)

internal suspend fun awaitEtaRetry(
    pause: Long,
    enabled: StateFlow<Boolean>,
    awaitConnection: suspend () -> Unit,
): Boolean = coroutineScope {
    if (!enabled.value) return@coroutineScope false
    val ready = async {
        delay(pause)
        awaitConnection()
        enabled.value
    }
    val disabled = async { enabled.first { !it } }
    try {
        select {
            ready.onAwait { it }
            disabled.onAwait { false }
        }
    } finally {
        ready.cancel()
        disabled.cancel()
    }
}
