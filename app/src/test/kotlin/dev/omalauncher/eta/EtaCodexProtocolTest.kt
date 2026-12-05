package dev.omalauncher.eta

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaCodexProtocolTest {
    @Test fun catalogExposesOnlyRecognizedOrdinaryEffortsForEachExactModel() {
        val catalog = etaCodexModels(JSONObject("""{"models":[
            {"slug":"model-a", "display_name":"Model A", "visibility":"list", "supported_reasoning_levels":[
                {"effort":"low","description":"Quick"}, {"effort":"xhigh"}, {"effort":"low"}, {"effort":"max"},
                {"effort":"ultra"}, {"effort":"persistent"}, {"effort":"future"}, {"effort":"HIGH"}, "medium", {}]},
            {"slug":"model-b","visibility":"list","supported_reasoning_levels":[{"effort":"minimal"}]},
            {"slug":"legacy","visibility":"list"},{"slug":"future","visibility":"list","supported_reasoning_levels":[{"effort":"ultra"}]}
        ]}""")).associateBy { it.slug }
        assertEquals(EtaReasoningOptions("model-a", listOf(EtaReasoningEffort.LOW, EtaReasoningEffort.XHIGH, EtaReasoningEffort.MAX)),
            catalog.getValue("model-a").reasoning)
        assertEquals(listOf(EtaReasoningEffort.MINIMAL), catalog.getValue("model-b").reasoning?.levels)
        assertNull(catalog.getValue("legacy").reasoning)
        assertNull(catalog.getValue("future").reasoning)
        assertNull(EtaReasoningEffort.fromWire("auto"))
        assertNull(EtaReasoningEffort.fromWire("ultra"))
        assertEquals(EtaReasoningEffort.NONE, EtaReasoningEffort.fromWire("none"))
    }

    @Test fun responsesSendsThePerRequestEffortAndNeverTransfersItToAnUnsupportedModel() = runBlocking {
        val routed = mutableListOf<FixtureConnection>()
        val terminal = """data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Done"}]}]}}"""
        val http = EtaCodexHttp { url -> FixtureConnection(url, 200, terminal + "\n\n").also(routed::add) }
        val session = EtaCodexSession("account", "subject", "test-token", "test-refresh", Long.MAX_VALUE)
        val provider = EtaCodexProvider(EtaCodexAuth(http))
        val choices = EtaReasoningOptions("model-a", listOf(EtaReasoningEffort.LOW, EtaReasoningEffort.HIGH))
        val config = EtaConfig("", "model-a", EtaProviderId.CODEX, session,
            codexSummaries = true, codexReasoning = choices, displayName = "Model A")
        val tools = object : EtaTools {
            override val specs = emptyList<EtaToolSpec>()
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult = error("No tools requested")
        }
        val agent = EtaAgent(tools, "Test agent", codex = provider)
        suspend fun request(selection: EtaConfig): JSONObject {
            assertEquals("Done", agent.run(selection, emptyList(), "Check my launcher") {})
            return JSONObject(routed.last().payload.toString())
        }
        val high = config.copy(reasoningEffort = EtaReasoningEffort.HIGH)
        assertEquals("Model A", config.modelLabel)
        assertEquals("model-a", config.copy(displayName = " ").modelLabel)
        val reasoning = request(high).getJSONObject("reasoning")
        assertEquals("auto", reasoning.getString("summary"))
        assertEquals("high", reasoning.getString("effort"))
        assertEquals("low", request(config.copy(codexSummaries = false, reasoningEffort = EtaReasoningEffort.LOW))
            .getJSONObject("reasoning").getString("effort"))
        assertFalse(request(config).getJSONObject("reasoning").has("effort"))
        assertFalse(request(high.copy(model = "model-b")).getJSONObject("reasoning").has("effort"))
        assertFalse(request(config.copy(reasoningEffort = EtaReasoningEffort.XHIGH)).getJSONObject("reasoning").has("effort"))
        assertFalse(request(high.copy(codexSummaries = false, codexReasoning = null)).has("reasoning"))
        assertTrue(config.copy(provider = EtaProviderId.DEEPSEEK).availableReasoning.isEmpty())
        assertNull(config.copy(provider = EtaProviderId.DEEPSEEK, reasoningEffort = EtaReasoningEffort.LOW).effectiveReasoning)
    }

    @Test fun publicSummaryIsRequestedOnlyForAnAdvertisedCapability() {
        val models = etaCodexModels(JSONObject("""{"models":[{"slug":"yes","visibility":"list","supports_reasoning_summaries":true},{"slug":"unknown","visibility":"list"}]}"""))
        assertTrue(models[0].supportsSummaries)
        assertFalse(models[1].supportsSummaries)
        val optedIn = etaCodexRequest("yes", JSONArray(), JSONArray(), publicSummary = models[0].supportsSummaries)
        val ordinary = etaCodexRequest("unknown", JSONArray(), JSONArray())
        assertEquals("auto", optedIn.getJSONObject("reasoning").getString("summary"))
        assertFalse(optedIn.getJSONObject("reasoning").has("effort"))
        assertFalse(ordinary.has("reasoning"))
    }

    @Test fun onlyExplicitSummaryIsShownOnceAndNeverAsAssistantAnswer() = runBlocking {
        val stream = listOf(
            """{"type":"response.reasoning_text.delta","delta":"PRIVATE"}""",
            """{"type":"response.reasoning_summary_text.delta","output_index":0,"summary_index":0,"delta":"Проверяю"}""",
            """{"type":"response.reasoning_summary_text.done","output_index":0,"summary_index":0,"text":"Проверяю контекст"}""",
            """{"type":"response.reasoning_summary_text.done","output_index":0,"summary_index":1,"text":"Готово"}""",
            """{"type":"response.completed","response":{"status":"completed","output":[{"type":"reasoning","encrypted_content":"SECRET","content":[{"type":"reasoning_text","text":"HIDDEN"}],"summary":[{"type":"summary_text","text":"Проверяю контекст"},{"type":"summary_text","text":"Готово"}]},{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Ответ"}]}]}}""",
        ).joinToString("") { "data: $it\n\n" }
        val summaries = StringBuilder()
        val answer = StringBuilder()
        val response = readEtaCodexResponse(stream.byteInputStream(), { summaries.append(it) }, { answer.append(it) })
        assertEquals("Проверяю контекст\nГотово", summaries.toString())
        assertEquals("Ответ", answer.toString())
        assertEquals("Ответ", response.getString("content"))
    }

    @Test
    fun callbackAcceptsOnlyMatchingStateAndSingleCode() {
        assertEquals("C+9", etaCodexCallbackCode("/auth/callback?state=s&code=C%2B9", "s"))
        for (target in listOf(
            "/auth/callback?state=wrong&code=C",
            "/auth/callback?state=s&state=s&code=C",
            "/auth/callback?state=s&code=C&code=B",
            "/auth/callback?state=s&iss=https%3A%2F%2Felsewhere.example&code=C",
            "https://elsewhere.example/auth/callback?state=s&code=C",
            "/auth/callback?state=s&code=C#fragment",
        )) assertThrows(EtaCodexAuthException::class.java) { etaCodexCallbackCode(target, "s") }
        assertThrows(EtaCodexAuthException::class.java) { etaCodexCallbackCode("/auth/callback?state=s&error=access_denied", "s") }
    }

    @Test
    fun signedIdentityRequiresThePinnedIssuerAudienceAndNonce() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = pair.public as RSAPublicKey
        val jwks = JSONObject().put("keys", JSONArray().put(JSONObject()
            .put("kid", "known").put("kty", "RSA").put("use", "sig").put("alg", "RS256")
            .put("n", encode(key.modulus.toByteArray())).put("e", encode(key.publicExponent.toByteArray()))))
        val claims = JSONObject()
            .put("iss", "https://auth.openai.com").put("aud", "app_EMoamEEZ73f0CkXaXp7hrann")
            .put("sub", "signed-account").put("iat", 1_000).put("exp", 1_300).put("nonce", "fresh")
        val header = encode("""{"alg":"RS256","kid":"known"}""".toByteArray())
        fun signed(payload: JSONObject): String {
            val data = "$header.${encode(payload.toString().toByteArray())}"
            val signature = Signature.getInstance("SHA256withRSA").apply { initSign(pair.private); update(data.toByteArray()) }
            return "$data.${encode(signature.sign())}"
        }
        val token = signed(claims)
        assertEquals("signed-account", etaCodexVerifyIdentity(token, jwks, "fresh", 1_050_000))
        assertThrows(EtaCodexAuthException::class.java) { etaCodexVerifyIdentity(token, jwks, "stale", 1_050_000) }
        val tampered = "$header.${encode(JSONObject(claims.toString()).put("sub", "other").toString().toByteArray())}.${token.substringAfterLast('.')}"
        assertThrows(EtaCodexAuthException::class.java) { etaCodexVerifyIdentity(tampered, jwks, "fresh", 1_050_000) }
        val wrongIssuer = signed(JSONObject(claims.toString()).put("iss", "https://elsewhere.example"))
        assertThrows(EtaCodexAuthException::class.java) { etaCodexVerifyIdentity(wrongIssuer, jwks, "fresh", 1_050_000) }
    }

    @Test
    fun responseToolResultsAndEncryptedReasoningRoundTrip() = runBlocking {
        val stream = """
            data: {"type":"response.output_text.delta","delta":"Looking"}

            data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"reasoning","id":"rs_1","encrypted_content":"signed"},{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Looking"}]},{"type":"function_call","id":"fc_1","call_id":"call_1","name":"list_apps","arguments":"{}","status":"completed"}]}}

        """.trimIndent().byteInputStream()
        val deltas = mutableListOf<String>()
        val assistant = readEtaCodexResponse(stream) { deltas += it }
        assertEquals(listOf("Looking"), deltas)
        assertEquals("tool_calls", assistant.getString("finish_reason"))
        assertEquals("call_1", assistant.getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", "Use the launcher tools."))
            .put(JSONObject().put("role", "user").put("content", "List apps"))
            .put(assistant)
            .put(JSONObject().put("role", "tool").put("tool_call_id", "call_1").put("content", "An app"))
        val tools = JSONArray("""[{"type":"function","function":{"name":"list_apps","parameters":{"type":"object"}}}]""")
        val request = etaCodexRequest("gpt-codex", messages, tools)
        assertEquals("Use the launcher tools.", request.getString("instructions"))
        assertFalse(request.getBoolean("store"))
        assertTrue(request.getBoolean("stream"))
        assertEquals("reasoning.encrypted_content", request.getJSONArray("include").getString(0))
        assertEquals("list_apps", request.getJSONArray("tools").getJSONObject(0).getString("name"))
        val input = request.getJSONArray("input")
        assertEquals("signed", input.getJSONObject(1).getString("encrypted_content"))
        assertEquals("call_1", input.getJSONObject(4).getString("call_id"))
        assertEquals("An app", input.getJSONObject(4).getString("output"))
    }

    @Test
    fun partialToolBatchCannotDispatch() = runBlocking {
        val bytes = """data: {"type":"response.output_item.done","item":{"type":"function_call","call_id":"call_1","name":"list_apps","arguments":"{}"},"output_index":0}""".toByteArray()
        assertTrue(runCatching { readEtaCodexResponse(ByteArrayInputStream(bytes)) {} }.isFailure)
    }

    @Test
    fun codex401RefreshesOnceBeforeReadingAnyStreamAndUsesOnlyOfficialEndpoints() = runBlocking {
        val routed = mutableListOf<FixtureConnection>()
        val accessClaims = """{"https://api.openai.com/auth":{"chatgpt_account_id":"account-1"}}"""
        val newToken = "e30." + encode(accessClaims.toByteArray()) + ".c2ln"
        val terminal = """data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Done"}]}]}}"""
        val http = EtaCodexHttp { url ->
            when (url) {
                ETA_CODEX_RESPONSES -> {
                    if (routed.none { it.url.toString() == url }) FixtureConnection(url, 401, "")
                    else FixtureConnection(url, 200, terminal)
                }
                "https://auth.openai.com/oauth/token" -> FixtureConnection(url, 200, JSONObject()
                    .put("access_token", newToken).put("token_type", "Bearer")
                    .put("expires_in", 3600).put("refresh_token", "rotated").toString())
                else -> error("Unexpected URL: " + url)
            }.also(routed::add)
        }
        val old = EtaCodexSession("account-1", "same-subject", "old-token", "refresh-token", System.currentTimeMillis() + 120_000L)
        val changes = mutableListOf<Pair<EtaCodexSession, EtaCodexSession>>()
        val provider = EtaCodexProvider(EtaCodexAuth(http)) { before, after -> changes += before to after }
        val result = provider.complete(EtaConfig("", "gpt-codex", EtaProviderId.CODEX, old),
            JSONArray().put(JSONObject().put("role", "user").put("content", "Check my launcher")),
            JSONArray()) {}
        assertEquals("Done", result.getString("content"))
        assertEquals(listOf(ETA_CODEX_RESPONSES, "https://auth.openai.com/oauth/token", ETA_CODEX_RESPONSES), routed.map { it.url.toString() })
        assertTrue(routed.none { it.instanceFollowRedirects })
        assertEquals("Bearer old-token", routed[0].getRequestProperty("Authorization"))
        assertEquals("Bearer " + newToken, routed[2].getRequestProperty("Authorization"))
        assertEquals("account-1", routed[2].getRequestProperty("ChatGPT-Account-Id"))
        assertEquals("responses=experimental", routed[2].getRequestProperty("OpenAI-Beta"))
        assertEquals("grant_type=refresh_token&client_id=app_EMoamEEZ73f0CkXaXp7hrann&refresh_token=refresh-token", routed[1].payload.toString())
        assertEquals(old, changes.single().first)
        assertEquals("rotated", changes.single().second.refreshToken)
        assertTrue(routed.first().neverReadInput)
    }

    @Test
    fun codexCatalogueOrdersOnlyVisibleModels() {
        val models = etaCodexModels(JSONObject("""{"models":[{"slug":"b","visibility":"list","display_name":"Second","priority":2},
            {"slug":"no","visibility":"hide"},{"slug":"a","visibility":"list","display_name":"First","priority":1}]}"""))
        assertEquals(listOf(EtaCodexModel("a", "First"), EtaCodexModel("b", "Second")), models)
    }

    @Test
    fun codexBrowserReceivesOnlyPkceChallengeAndExchangesTheValidatedCallback() = runBlocking {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val public = pair.public as RSAPublicKey
        val jwks = JSONObject().put("keys", JSONArray().put(JSONObject()
            .put("kid", "pinned").put("kty", "RSA").put("use", "sig").put("alg", "RS256")
            .put("n", encode(public.modulus.toByteArray())).put("e", encode(public.publicExponent.toByteArray()))))
        var nonce = ""
        fun signedId(): String {
            val payload = JSONObject().put("iss", "https://auth.openai.com").put("aud", ETA_CODEX_CLIENT)
                .put("sub", "verified").put("iat", 1_000).put("exp", 1_300).put("nonce", nonce)
            val unsigned = encode("""{"alg":"RS256","kid":"pinned"}""".toByteArray()) + "." + encode(payload.toString().toByteArray())
            val sign = Signature.getInstance("SHA256withRSA").apply { initSign(pair.private); update(unsigned.toByteArray()) }
            return unsigned + "." + encode(sign.sign())
        }
        val account = """{"https://api.openai.com/auth":{"chatgpt_account_id":"browser-account"}}"""
        val access = "e30." + encode(account.toByteArray()) + ".c2ln"
        val routes = mutableListOf<FixtureConnection>()
        val auth = EtaCodexAuth(EtaCodexHttp { url ->
            when (url) {
                "https://auth.openai.com/oauth/token" -> FixtureConnection(url, 200, JSONObject()
                    .put("id_token", signedId()).put("access_token", access).put("token_type", "Bearer")
                    .put("expires_in", 3600).put("refresh_token", "new-refresh").toString())
                "https://auth.openai.com/.well-known/jwks.json" -> FixtureConnection(url, 200, jwks.toString())
                else -> error("Unexpected URL: " + url)
            }.also(routes::add)
        }, { 1_050_000L }, 0)
        lateinit var authQuery: Map<String, String>
        val authenticated = auth.loginUrl { link ->
            val uri = URI(link)
            assertEquals("https", uri.scheme)
            assertEquals("auth.openai.com", uri.host)
            assertEquals("/oauth/authorize", uri.path)
            authQuery = decodedForm(uri.rawQuery)
            nonce = authQuery.getValue("nonce")
            val callback = URI(authQuery.getValue("redirect_uri"))
            assertEquals("127.0.0.1", callback.host)
            assertEquals("S256", authQuery["code_challenge_method"])
            assertFalse(authQuery.containsKey("code_verifier"))
            val state = authQuery.getValue("state")
            fun send(query: String) {
                Socket(callback.host, callback.port).use { socket ->
                    val wire = "GET /auth/callback?" + query + " HTTP/1.1\r\nHost: " + callback.authority + "\r\n\r\n"
                    socket.getOutputStream().write(wire.toByteArray())
                }
            }
            send("state=bad&code=malformed")
            send("state=" + state + "&code=single-use")
        }
        assertEquals("verified", authenticated.subject)
        assertEquals("browser-account", authenticated.accountId)
        assertEquals(4_650_000L, authenticated.expiresAt)
        val exchanged = decodedForm(routes.first().payload.toString())
        assertEquals("single-use", exchanged["code"])
        val hash = MessageDigest.getInstance("SHA-256").digest(exchanged.getValue("code_verifier").toByteArray())
        assertEquals(authQuery["code_challenge"], encode(hash))
    }

    private fun decodedForm(value: String): Map<String, String> = value.split('&').associate { entry ->
        URLDecoder.decode(entry.substringBefore('='), "UTF-8") to URLDecoder.decode(entry.substringAfter('='), "UTF-8")
    }

    private class FixtureConnection(url: String, private val status: Int, private val body: String) :
        HttpURLConnection(URI(url).toURL()) {
        val payload = ByteArrayOutputStream()
        var neverReadInput = true
            private set
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getOutputStream() = payload
        override fun getInputStream() = body.byteInputStream().also { neverReadInput = false }
    }

    private fun encode(value: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(value)
}
