/*
 * Copyright © 2026 蛮吉 (Mangi-11). Adapted for Omalauncher Personal on 2026-12-03
 * from Eta v4.0.0 AgentModelRetry.complete and AgentModelFailure's transient statuses.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package dev.omalauncher.eta.vendor

import dev.omalauncher.eta.EtaHttpException
import java.net.ConnectException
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
    ): JSONObject {
        var retries = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            var emittedText = false
            try {
                return request { delta ->
                    emittedText = true
                    onText(delta)
                }
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                val retryable = when (failure) {
                    is EtaHttpException -> failure.status in TRANSIENT_STATUS
                    is SocketTimeoutException, is ConnectException -> true
                    else -> false
                }
                if (!retryable || emittedText || hasVisibleSummary() || retries == MAX_RETRIES) throw failure
                retries += 1
                val delayMs = BASE_DELAY_MS shl (retries - 1)
                waitBeforeRetry(delayMs)
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private companion object {
        const val MAX_RETRIES = 3
        const val BASE_DELAY_MS = 2_000L
        val TRANSIENT_STATUS = setOf(408, 500, 502, 503, 504, 524, 529)
    }
}
