package dev.omalauncher.widgets

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal class KwgtStatusQuery<S>(
    private val timeoutMillis: Long,
    private val newSignal: () -> S,
    private val cancelSignal: (S) -> Unit,
) {
    class Busy : IOException("a previous KWGT status request is still in progress; wait for Kustom Widget to respond and try again")
    class TimedOut : IOException("Kustom Widget did not answer the status request; reopen Kustom Widget and try again")

    private val occupied = AtomicBoolean()
    private val io = Dispatchers.IO.asExecutor()

    suspend fun <T> read(query: (S) -> T): T {
        val result = withTimeoutOrNull(timeoutMillis) { Result.success(awaitQuery(query)) } ?: throw TimedOut()
        return result.getOrThrow()
    }

    private suspend fun <T> awaitQuery(query: (S) -> T): T = suspendCancellableCoroutine { continuation ->
        val signal = newSignal()
        if (!occupied.compareAndSet(false, true)) {
            continuation.resumeWith(Result.failure(Busy()))
            return@suspendCancellableCoroutine
        }
        val workers = AtomicInteger(1)
        fun workerFinished() {
            if (workers.decrementAndGet() == 0) occupied.set(false)
        }
        continuation.invokeOnCancellation {
            if (workers.compareAndSet(1, 2)) io.execute {
                try {
                    runCatching { cancelSignal(signal) }.onFailure { Log.w("KWGT", "cannot cancel the status query", it) }
                } finally {
                    workerFinished()
                }
            }
        }
        io.execute {
            val result = try {
                if (continuation.isActive) runCatching { query(signal) } else null
            } finally {
                workerFinished()
            }
            if (result != null) continuation.resumeWith(result)
        }
    }
}
