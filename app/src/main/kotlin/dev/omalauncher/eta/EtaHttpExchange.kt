package dev.omalauncher.eta

import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val etaTransport = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal fun Exception.isTransportDisconnect(): Boolean {
    if (javaClass != IOException::class.java && javaClass != ProtocolException::class.java && javaClass != SSLException::class.java) return false
    val failure = cause
    if (failure != null) return failure is EOFException || failure is SocketException || failure is SocketTimeoutException
    return message == "Premature EOF" || message == "unexpected end of stream" ||
        message?.startsWith("unexpected end of stream on ") == true
}

internal suspend fun HttpURLConnection.etaResponseCode(): Int =
    runInterruptible { responseCode }.also { currentCoroutineContext().ensureActive() }

internal suspend fun <T> HttpURLConnection.etaExchange(exchange: suspend () -> T): T {
    val caller = currentCoroutineContext()
    caller.ensureActive()
    val transport = etaTransport.async(caller.minusKey(Job) + Dispatchers.IO) {
        caller.ensureActive()
        exchange()
    }
    try {
        return transport.await()
    } finally {
        transport.cancel()
        val close = etaTransport.launch {
            try {
                disconnect()
            } catch (_: Exception) {
                return@launch
            }
        }
        withContext(NonCancellable) {
            withTimeoutOrNull(250L) {
                close.join()
                transport.join()
            }
        }
    }
}
