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
    val networkReady: () -> Boolean,
    val waitForRetry: suspend (Long) -> Boolean,
) {
    constructor(enabled: () -> Boolean, waitForRetry: suspend (Long) -> Boolean) : this(enabled, { true }, waitForRetry)
}

internal fun etaApiContinuity(
    network: EtaNetworkMonitor?,
    enabled: StateFlow<Boolean>,
    onNetworkWait: (Boolean) -> Unit,
): EtaContinuity {
    fun ready() = network?.current(requireValidated = true) != EtaNetworkStatus.Offline
    return EtaContinuity({ enabled.value }, ::ready) { pause ->
        awaitEtaRetry(pause, enabled) {
            if (network != null && !ready()) {
                onNetworkWait(true)
                try {
                    network.awaitConnection(requireValidated = true)
                } finally {
                    onNetworkWait(false)
                }
            }
        }
    }
}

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
