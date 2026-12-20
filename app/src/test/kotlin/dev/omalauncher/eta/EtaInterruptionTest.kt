package dev.omalauncher.eta

import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaInterruptionTest {
    @Test fun pausedRequestYieldsEvenWhenTheServerNeverOpensTheResponse() = runBlocking {
        val tasks = EtaTaskScheduler { 1 }
        val slot = tasks.submit(false)
        val next = tasks.submit(false)
        val started = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<String>()
        val control = EtaApiControl(onPark = {
            if (it) assertTrue(tasks.park(slot)) else assertTrue(tasks.rejoin(slot))
        }, awaitSlot = { slot.await() })
        val run = async {
            val result = control.request { started.complete(Unit); reply.await() }
            control.awaitActive()
            result
        }
        try {
            withTimeout(3_000) {
                started.await()
                assertTrue(control.pause())
                yield()
                assertFalse(next.queued)
                assertTrue(control.resume())
                assertTrue(slot.queued)
                reply.complete("done")
                yield()
                assertFalse(run.isCompleted)
                tasks.finish(next)
                assertEquals("done", run.await())
            }
        } finally {
            run.cancelAndJoin()
            tasks.finish(slot)
            tasks.finish(next)
        }
    }

    @Test fun realHttpStreamIsInterruptedOnceAndAnOldToolCallCannotLeakThrough() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val pool = Executors.newFixedThreadPool(2)
        server.executor = pool
        val requests = CopyOnWriteArrayList<JSONObject>()
        val release = CountDownLatch(1)
        val firstText = CompletableDeferred<Unit>()
        val received = mutableListOf<String>()
        val totals = mutableListOf<Long>()
        val executed = mutableListOf<String>()
        val tools = object : EtaTools {
            override val specs = listOf(EtaToolSpec("arch_run", "test", JSONObject()))
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                executed.add(name)
                return EtaToolResult("not expected")
            }
        }
        server.createContext("/chat") { exchange ->
            val request = exchange.requestBody.bufferedReader().use { JSONObject(it.readText()) }
            requests.add(request)
            exchange.responseHeaders.set("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { stream ->
                fun emit(json: String) {
                    stream.write(("data: " + json + "\n\n").toByteArray())
                    stream.flush()
                }
                if (requests.size == 1) {
                    emit("""{"choices":[{"delta":{"content":"earlier"}}]}""")
                    release.await(14, TimeUnit.SECONDS)
                    try {
                        emit("""{"choices":[{"delta":{"tool_calls":[{"id":"stale","function":{"name":"arch_run","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""")
                    } catch (_: java.io.IOException) {
                        return@use
                    }
                } else {
                    emit("""{"choices":[{"delta":{"content":"updated"},"finish_reason":"stop"}]}""")
                    emit("""{"choices":[],"usage":{"total_tokens":87}}""")
                    emit("[DONE]")
                }
            }
        }
        server.start()
        try {
            val url = URL("http://127.0.0.1:${server.address.port}/chat")
            val agent = EtaAgent(tools, "test") { url.openConnection() as HttpURLConnection }
            val control = EtaApiControl(onTokens = { totals.add(it) })
            var checkpoint = emptyList<EtaMessage>()
            val run = async {
                agent.run(EtaConfig("local-fixture", "test", EtaProviderId.OPENAI), emptyList(), "Message 1", "",
                    control = control, onTranscript = { checkpoint = it }) {
                    if (it is EtaEvent.Text) {
                        received += it.delta
                        if (it.delta == "earlier") firstText.complete(Unit)
                    }
                }
            }
            withTimeout(8_000) {
                firstText.await()
                assertTrue(control.steer(EtaLocalSteerRequest("new", "Message 2")))
                assertEquals("updated", run.await())
            }
            assertEquals(2, requests.size)
            assertTrue(requests.all { it.getJSONObject("stream_options").getBoolean("include_usage") })
            assertEquals(listOf("earlier", "updated"), received)
            assertFalse(requests.last().toString().contains("earlier"))
            assertTrue(requests.last().toString().contains("Message 1"))
            assertTrue(requests.last().toString().contains("Message 2"))
            assertEquals(listOf("Message 2", "updated"), checkpoint.map { it.text })
            assertEquals(listOf(87L), totals)
            assertTrue(executed.isEmpty())
        } finally {
            release.countDown()
            server.stop(0)
            pool.shutdownNow()
        }
        Unit
    }

    @Test fun missingOrChangedFileDigestNeverConfirmsAWrite() = runBlocking {
        val dir = Files.createTempDirectory("eta-digest").toFile()
        try {
            for (hash in listOf("", "f".repeat(64))) {
                val arch = EtaArchTools({ true }, {
                    ProcessBuilder("/bin/sh", "-c", "printf '%s' '$hash'").start()
                }, { it.destroyForcibly() })
                val write = arch.execute("arch_write_file", JSONObject().put("path", dir.resolve("note").path).put("text", "Hello"))
                assertTrue(write.isError)
                assertTrue(write.outcomeUnknown)
                assertFalse(JSONObject(write.text).getBoolean("verified"))
            }
        } finally {
            dir.delete()
        }
        Unit
    }
}
