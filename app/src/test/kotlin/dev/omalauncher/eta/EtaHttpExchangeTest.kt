package dev.omalauncher.eta

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EtaHttpExchangeTest {
    @Test fun cancellingBeforeHeadersDoesNotWaitForAnUncooperativeSocketOrDeliverALateReply() = runBlocking {
        val waiting = CompletableDeferred<Unit>()
        val released = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val drained = CountDownLatch(1)
        val delivered = AtomicBoolean()
        val http = object : HttpURLConnection(URL("https://example.invalid")) {
            override fun connect() = Unit
            override fun usingProxy() = false
            override fun disconnect() {
                closed.countDown()
                released.await(6, TimeUnit.SECONDS)
            }
            override fun getResponseCode(): Int {
                waiting.complete(Unit)
                while (true) {
                    try {
                        released.await(6, TimeUnit.SECONDS)
                        return 200
                    } catch (_: InterruptedException) {
                        continue
                    }
                }
            }
        }
        val call = launch {
            http.etaExchange {
                try {
                    http.etaResponseCode()
                    delivered.set(true)
                } finally {
                    drained.countDown()
                }
            }
        }
        try {
            withTimeout(2_000) {
                waiting.await()
                call.cancelAndJoin()
            }
            assertTrue(closed.await(1, TimeUnit.SECONDS))
            assertTrue(call.isCancelled)
        } finally {
            released.countDown()
        }
        assertTrue(drained.await(2, TimeUnit.SECONDS))
        assertFalse(delivered.get())
    }

    @Test fun cancellingALiveLoopbackRequestDoesNotNeedTheServerToReply() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 3_000
            val socket = async(Dispatchers.IO) { server.accept() }
            val connection = URL("http://127.0.0.1:${server.localPort}/waiting").openConnection() as HttpURLConnection
            val call = launch {
                connection.etaExchange {
                    connection.readTimeout = 6_000
                    connection.etaResponseCode()
                }
            }
            socket.await().use { client ->
                client.soTimeout = 3_000
                assertTrue(client.getInputStream().read() >= 0)
                withTimeout(2_000) { call.cancelAndJoin() }
                assertTrue(call.isCancelled)
            }
        }
    }
}
