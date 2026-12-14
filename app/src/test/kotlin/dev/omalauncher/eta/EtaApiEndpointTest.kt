package dev.omalauncher.eta

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaApiEndpointTest {
    private val custom = EtaProviderId.CUSTOM
    private val token = "local-test-secret-123"

    @Test fun supportsPathsAndLocalServersWithoutChangingBuiltIns() {
        for (input in listOf("https://HOST.example:443", "https://host.example/v1/",
            "https://HOST.example/v1/chat/completions/", "https://host.example/v1/models")) {
            assertEquals("https://host.example/v1", etaNormalizeBaseUrl(input))
        }
        assertEquals("https://api.example:8443/team/v2", etaNormalizeBaseUrl("https://api.example:8443/team/v2/"))
        assertEquals("http://[::1]:8000/v1", etaNormalizeBaseUrl("http://[::1]:8000"))
        assertEquals("http://localhost:9000/v1", etaNormalizeBaseUrl("http://localhost:9000/v1"))
        for (provider in EtaProviderId.entries.filter { it.completionsUrl != null }) {
            assertEquals(provider.completionsUrl, etaApiBase(provider, "https://wrong.example") + "/chat/completions")
        }
    }

    @Test fun malformedAndAmbiguousAddressesAreNotUsed() {
        for (invalid in listOf("ftp://models.test", "http://host.example", "http://localhost.evil", "http://127.0.0.1@host",
            "https://name:key@host/v1", "https://host/v1?key=x", "https://host/#abc", "https://host:0",
            "https://host:65536/v1", "https://host/v1/../x", "https://host/a%2fb", "https://host//models",
            "https://host/v1/models/chat/completions", "https://host/v1/models/models", "https://host\\@test/path")) {
            assertNull(invalid, etaNormalizeBaseUrl(invalid))
        }
        assertThrows(IllegalArgumentException::class.java) { etaApiBase(custom, null) }
    }

    @Test fun modelIdsPreserveCaseAndIgnoreBadRowsAndDuplicates() {
        assertEquals(listOf("Alpha/b", "z:1"), etaApiModels(JSONObject("""{"data":[{"id":"z:1"}, {}, null,
            {"id":"z:1"}, {"id":"bad id"}, {"id":"Alpha/b"}, {"id":5}, {"id":""}]}""")))
    }

    private val noTools = object : EtaTools {
        override val specs = emptyList<EtaToolSpec>()
        override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult = error("no tools")
    }

    @Test fun listAndChatUseSameBaseAndNeverRefetchModelsBeforeSending() = runBlocking {
        val seen = CopyOnWriteArrayList<Triple<String, String, String?>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val root = "http://127.0.0.1:${server.address.port}"
        val base = "$root/team/v1"
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            seen += Triple(exchange.requestMethod, path, exchange.requestHeaders.getFirst("Authorization"))
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            val answer = when (path) {
                "/team/v1/models" -> """{"data":[{"id":"my-model"}]}"""
                "/team/v1/chat/completions" -> {
                    val id = JSONObject(body).getString("model")
                    """{"choices":[{"message":{"role":"assistant","content":"$id reply"},"finish_reason":"stop"}]}"""
                }
                else -> {
                    exchange.responseHeaders.add("Location", "$base/models")
                    exchange.sendResponseHeaders(302, -1)
                    exchange.close()
                    return@createContext
                }
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, answer.size.toLong())
            exchange.responseBody.use { it.write(answer) }
        }
        server.start()
        try {
            val model = etaFetchApiModels(custom, base, token).single()
            val agent = EtaAgent(noTools, "chat")
            for (key in listOf(token, "")) {
                val config = EtaConfig(key, model, custom, baseUrl = base)
                assertEquals("my-model reply", agent.run(config, emptyList(), "hello") {})
            }
            val redirect = runCatching { etaFetchApiModels(custom, "$root/redirect", token) }.exceptionOrNull()
            assertEquals(302, (redirect as EtaHttpException).status)
            assertEquals(listOf(
                Triple("GET", "/team/v1/models", "Bearer $token"),
                Triple("POST", "/team/v1/chat/completions", "Bearer $token"),
                Triple("POST", "/team/v1/chat/completions", null),
                Triple("GET", "/redirect/models", "Bearer $token"),
            ), seen)
        } finally {
            server.stop(0)
        }
    }
}
