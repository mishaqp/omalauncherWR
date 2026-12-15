package dev.omalauncher.eta

import java.net.HttpURLConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun HttpURLConnection.etaSendBody(body: ByteArray) {
    setFixedLengthStreamingMode(body.size)
    currentCoroutineContext().ensureActive()
    outputStream.use {
        currentCoroutineContext().ensureActive()
        it.write(body)
    }
}

internal suspend fun HttpURLConnection.etaStatus(): Int {
    currentCoroutineContext().ensureActive()
    val status = responseCode
    currentCoroutineContext().ensureActive()
    return status
}

internal suspend fun <T> etaHttpRequest(http: HttpURLConnection, operation: suspend () -> T): T {
    val caller = currentCoroutineContext()
    caller.ensureActive()
    val owner = SupervisorJob()
    val io = CoroutineScope(caller + owner + Dispatchers.IO)
    val request = io.async {
        caller.ensureActive()
        operation()
    }
    try {
        return request.await()
    } finally {
        request.cancel()
        val close = io.async { http.disconnect() }
        owner.complete()
        withContext(NonCancellable) {
            withTimeoutOrNull(250L) {
                close.join()
                request.join()
            }
        }
    }
}
