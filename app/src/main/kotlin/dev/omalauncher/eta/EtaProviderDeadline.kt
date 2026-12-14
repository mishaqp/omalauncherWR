package dev.omalauncher.eta

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class EtaProviderTimeout(cause: Throwable? = null) : IOException("The provider timed out", cause)

internal class EtaProviderProgress(val readTimeoutMs: Int) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<EtaProviderProgress>
    private val latest = AtomicLong(System.nanoTime())
    fun mark() = latest.set(System.nanoTime())
    fun idleMillis(): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - latest.get())
}

internal suspend fun etaProviderProgress() {
    currentCoroutineContext()[EtaProviderProgress]?.mark()
}

internal data class EtaProviderBudget(val idleMs: Long? = null, val readTimeoutMs: Int = 0) {
    suspend fun <T : Any> run(request: suspend () -> T): T {
        val progress = EtaProviderProgress(readTimeoutMs)
        return try {
            withContext(progress) {
                val limit = idleMs ?: return@withContext request()
                coroutineScope {
                    val watchdog = launch {
                        var left = limit
                        while (left > 0) {
                            delay(left)
                            left = limit - progress.idleMillis()
                        }
                        throw EtaProviderTimeout()
                    }
                    try {
                        request()
                    } finally {
                        watchdog.cancel()
                    }
                }
            }
        } catch (failure: SocketTimeoutException) {
            currentCoroutineContext().ensureActive()
            throw EtaProviderTimeout(failure)
        }
    }
}
