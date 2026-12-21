/*
 * Copyright © 2026 蛮吉 (Mangi-11). Adapted for Omalauncher Personal on 2026-12-03
 * from Eta v4.0.0 AgentModelRetry.complete and AgentModelFailure's transient statuses.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package dev.omalauncher.eta.vendor

import dev.omalauncher.eta.EtaApiControl
import dev.omalauncher.eta.EtaDiagnosticsIssue
import dev.omalauncher.eta.EtaProviderTimeout
import dev.omalauncher.eta.etaRetryDelay
import dev.omalauncher.eta.EtaHttpException
import dev.omalauncher.eta.EtaResponseFailure
import dev.omalauncher.eta.isTransportDisconnect
import java.io.EOFException
import java.net.SocketException
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal class AgentModelRetry(
    private val waitBeforeRetry: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun complete(
        request: suspend (suspend (String) -> Unit) -> JSONObject,
        onText: suspend (String) -> Unit,
        hasVisibleSummary: () -> Boolean = { false },
        control: EtaApiControl? = null,
        onRetry: suspend (Exception, Long) -> Unit = { _, _ -> },
    ): JSONObject {
        var retries = 0
        var rejectedBeforeOutput = true
        while (true) {
            currentCoroutineContext().ensureActive()
            if (retries > 0) control?.awaitProvider()
            var emittedText = false
            var deliveryFailed = false
            try {
                return request { delta ->
                    emittedText = true
                    deliveryFailed = true
                    onText(delta)
                    deliveryFailed = false
                }
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                if (deliveryFailed) throw failure
                val continuous = control?.continuity?.enabled() == true
                if (!continuous && (emittedText || hasVisibleSummary() || retries >= MAX_RETRIES)) throw failure
                val minimumDelay = when (failure) {
                    is EtaHttpException -> when (failure.status) {
                        429 -> (if (continuous) failure.serverDelayMs else failure.retryAfterMs) ?: throw failure
                        in TRANSIENT_STATUS -> when {
                            continuous -> failure.serverDelayMs ?: 0L
                            failure.serverDelayMs == null -> 0L
                            else -> failure.retryAfterMs ?: throw failure
                        }
                        else -> throw failure
                    }
                    is EtaResponseFailure -> when {
                        failure.issue == EtaDiagnosticsIssue.EmptyReply && retries == 0 && !emittedText && !hasVisibleSummary() -> 0L
                        failure.issue == EtaDiagnosticsIssue.StreamInterrupted && continuous -> 0L
                        else -> throw failure
                    }
                    is EtaProviderTimeout, is SocketTimeoutException, is SocketException, is UnknownHostException, is EOFException -> 0L
                    else -> if (continuous && failure.isTransportDisconnect()) 0L else throw failure
                }
                rejectedBeforeOutput = rejectedBeforeOutput && failure is EtaHttpException &&
                    failure.status in REJECTED && !emittedText && !hasVisibleSummary()
                val delay = maxOf(etaRetryDelay(retries), minimumDelay)
                val issue = if (failure.isTransportDisconnect()) {
                    EtaResponseFailure(EtaDiagnosticsIssue.StreamInterrupted, "Provider stream was interrupted")
                } else failure
                onRetry(issue, delay)
                if (continuous) {
                    if (!control.retryAfter(delay, rejectedBeforeOutput)) throw failure
                } else waitBeforeRetry(delay)
                retries = (retries + 1).coerceAtMost(7)
            }
        }
    }

    private companion object {
        const val MAX_RETRIES = 3
        val REJECTED = setOf(429, 503, 529)
        val TRANSIENT_STATUS = setOf(408, 500, 502, 503, 504, 524, 529)
    }
}
