/*
 * Copyright © 2026 蛮吉 (Mangi-11). Adapted from Eta v4.0.0.
 * https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/agent/auth/ProviderOAuthClient.kt
 * https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/agent/auth/LoopbackAuthorizationReceiver.kt
 * SPDX-License-Identifier: GPL-3.0-only
 * Omalauncher Personal modification, 2026-12-03.
 */
package dev.omalauncher.eta

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal const val ETA_CODEX_MODELS = "https://chatgpt.com/backend-api/codex/models?client_version=4.0.0"
internal const val ETA_CODEX_RESPONSES = "https://chatgpt.com/backend-api/codex/responses"
private const val TOKEN_ENDPOINT = "$ETA_CODEX_ISSUER/oauth/token"
private const val JWKS_ENDPOINT = "$ETA_CODEX_ISSUER/.well-known/jwks.json"
private const val CODEX_SCOPE = "openid profile email offline_access"

internal class EtaCodexAuth(
    internal val http: EtaCodexHttp = EtaCodexHttp(),
    private val now: () -> Long = System::currentTimeMillis,
    private val callbackPort: Int = ETA_CODEX_PORT,
) {
    suspend fun login(openBrowser: (Uri) -> Unit): EtaCodexSession = loginUrl { openBrowser(Uri.parse(it)) }

    internal suspend fun loginUrl(openBrowser: (String) -> Unit): EtaCodexSession {
        val caller = currentCoroutineContext().minusKey(Job)
        val state = randomValue()
        val nonce = randomValue()
        val verifier = randomValue()
        val challenge = encode64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        return withContext(Dispatchers.IO) {
            val receiver = try {
                CodeReceiver(callbackPort)
            } catch (_: IOException) {
                throw EtaCodexAuthException("oauth_callback_unavailable", "Cannot start Codex sign-in callback on port 1455")
            }
            receiver.use {
                val url = "$ETA_CODEX_ISSUER/oauth/authorize?" + form(mapOf(
                    "client_id" to ETA_CODEX_CLIENT, "response_type" to "code", "redirect_uri" to it.redirectUri,
                    "scope" to CODEX_SCOPE, "state" to state, "nonce" to nonce, "code_challenge_method" to "S256",
                    "code_challenge" to challenge, "id_token_add_organizations" to "true",
                    "codex_cli_simplified_flow" to "true", "originator" to "eta",
                ))
                withContext(caller) { openBrowser(url) }
                val code = it.awaitCode(state)
                val response = exchange(mapOf(
                    "grant_type" to "authorization_code", "client_id" to ETA_CODEX_CLIENT, "code" to code,
                    "code_verifier" to verifier, "redirect_uri" to it.redirectUri,
                ))
                credential(response, nonce, null)
            }
        }
    }

    suspend fun refresh(session: EtaCodexSession): EtaCodexSession {
        if (session.refreshToken.isBlank()) throw EtaCodexAuthException("oauth_session_expired", "Sign in to Codex again")
        val response = exchange(mapOf(
            "grant_type" to "refresh_token", "client_id" to ETA_CODEX_CLIENT, "refresh_token" to session.refreshToken,
        ))
        return credential(response, null, session)
    }

    private suspend fun exchange(fields: Map<String, String>): JSONObject =
        http.request(TOKEN_ENDPOINT, "application/json", form(fields).toByteArray(Charsets.UTF_8), "application/x-www-form-urlencoded") {
            val status = it.responseCode
            if (status !in 200..299) {
                val error = it.errorStream?.let { stream -> runCatching { etaCodexReadJson(stream, 256 * 1024).optString("error") }.getOrNull() }
                if (error in setOf("invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused")) {
                    throw EtaCodexAuthException("oauth_session_expired", "Sign in to Codex again")
                }
                throw EtaCodexAuthException("oauth_request_failed", "Codex sign-in request failed (HTTP $status)")
            }
            try {
                etaCodexReadJson(it.inputStream, 256 * 1024)
            } catch (_: org.json.JSONException) {
                throw EtaCodexAuthException("oauth_invalid_response", "Codex returned an invalid sign-in response")
            }
        }

    private suspend fun credential(data: JSONObject, nonce: String?, previous: EtaCodexSession?): EtaCodexSession {
        fun invalid(): Nothing = throw EtaCodexAuthException("oauth_invalid_response", "Codex returned incomplete credentials")
        fun field(name: String): String? = (data.opt(name) as? String)?.takeIf { it.isNotBlank() && it.length <= 65_536 && it.none(Char::isISOControl) }
        if (!data.optString("token_type").equals("Bearer", ignoreCase = true)) invalid()
        val accessToken = field("access_token") ?: invalid()
        val seconds = data.optLong("expires_in", -1)
        if (seconds !in 1..31_536_000) invalid()
        val idToken = field("id_token")
        val subject = if (idToken != null) {
            val jwks = http.request(JWKS_ENDPOINT, "application/json") {
                if (it.responseCode !in 200..299) throw EtaCodexAuthException("oidc_keys_unavailable", "Codex identity keys are unavailable")
                etaCodexReadJson(it.inputStream, 256 * 1024)
            }
            etaCodexVerifyIdentity(idToken, jwks, nonce, now())
        } else previous?.subject ?: invalid()
        val account = etaCodexAccountId(accessToken)
        if (previous != null && (previous.subject != subject || previous.accountId != account)) {
            throw EtaCodexAuthException("oauth_account_mismatch", "The refreshed Codex account does not match the signed-in account")
        }
        return EtaCodexSession(account, subject, accessToken, field("refresh_token") ?: previous?.refreshToken.orEmpty(), now() + seconds * 1000)
    }

    private fun randomValue(): String = encode64(ByteArray(32).also { SecureRandom().nextBytes(it) })

    private fun encode64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

internal class EtaCodexHttp(private val connect: (String) -> HttpURLConnection = {
    URI(it).toURL().openConnection() as HttpURLConnection
}) {
    suspend fun <T> request(
        url: String,
        accept: String,
        body: ByteArray? = null,
        contentType: String? = null,
        headers: Map<String, String> = emptyMap(),
        consume: suspend (HttpURLConnection) -> T,
    ): T = coroutineScope {
        require(url in setOf(TOKEN_ENDPOINT, JWKS_ENDPOINT, ETA_CODEX_MODELS, ETA_CODEX_RESPONSES))
        val http = connect(url)
        val closer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                http.disconnect()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                http.instanceFollowRedirects = false
                http.useCaches = false
                http.connectTimeout = 15_000
                http.readTimeout = if (url == ETA_CODEX_RESPONSES) currentCoroutineContext()[EtaProviderProgress]?.readTimeoutMs ?: 60_000 else 30_000
                http.setRequestProperty("Accept", accept)
                http.setRequestProperty("User-Agent", "Eta")
                headers.forEach(http::setRequestProperty)
                if (body != null) {
                    require(body.size <= 2 * 1024 * 1024) { "Codex request exceeded 2 MiB" }
                    http.requestMethod = "POST"
                    http.doOutput = true
                    http.setRequestProperty("Content-Type", requireNotNull(contentType))
                    http.setFixedLengthStreamingMode(body.size)
                    http.outputStream.use { it.write(body) }
                }
                consume(http)
            }
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            throw failure
        } finally {
            closer.cancel()
        }
    }
}

internal fun etaCodexReadJson(input: java.io.InputStream, maxBytes: Int): JSONObject = input.use {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val size = it.read(buffer)
        if (size == -1) break
        total += size
        if (total > maxBytes) throw IOException("Codex response exceeded its limit")
        output.write(buffer, 0, size)
    }
    JSONObject(output.toString(Charsets.UTF_8.name()))
}

private fun form(fields: Map<String, String>): String = fields.entries.joinToString("&") { (key, value) ->
    URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
}

private class CodeReceiver(port: Int) : AutoCloseable {
    private val server = ServerSocket(port, 4, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 500 }
    private val authority = "127.0.0.1:" + server.localPort
    val redirectUri = "http://" + authority + ETA_CODEX_CALLBACK

    suspend fun awaitCode(state: String): String {
        val deadline = System.nanoTime() + 600_000_000_000L
        while (System.nanoTime() < deadline) {
            currentCoroutineContext().ensureActive()
            val connection = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            connection.use { socket ->
                try {
                    val target = readRequest(socket)
                    val code = etaCodexCallbackCode(target, state)
                    runCatching { respond(socket, "200 OK", "Return to Eta to finish signing in.") }
                    return code
                } catch (error: EtaCodexAuthException) {
                    runCatching { respond(socket, "400 Bad Request", "Codex sign-in did not finish.") }
                    if (error.code != "oauth_callback_invalid") throw error
                } catch (_: IOException) {
                    currentCoroutineContext().ensureActive()
                }
            }
        }
        throw EtaCodexAuthException("oauth_login_expired", "Codex sign-in timed out")
    }

    private fun readRequest(socket: Socket): String {
        socket.soTimeout = 1000
        val deadline = System.nanoTime() + 3_000_000_000L
        val bytes = ByteArrayOutputStream()
        val input = socket.getInputStream()
        var ending = 0
        while (bytes.size() < 16_384 && System.nanoTime() < deadline) {
            val byte = input.read()
            if (byte < 0) break
            bytes.write(byte)
            ending = (ending shl 8) or byte
            if (ending == 0x0d0a0d0a) {
                val lines = bytes.toString(Charsets.US_ASCII.name()).split("\r\n")
                val request = lines.first().split(' ')
                val host = lines.drop(1).filter { it.startsWith("Host:", ignoreCase = true) }.singleOrNull()
                if (request.size == 3 && request[0] == "GET" && request[2] in setOf("HTTP/1.1", "HTTP/1.0") &&
                    host?.substringAfter(':')?.trim() == authority) return request[1]
                break
            }
        }
        throw EtaCodexAuthException("oauth_callback_invalid", "Codex returned an invalid login callback")
    }

    private fun respond(socket: Socket, status: String, message: String) {
        val body = "<!doctype html><meta charset=utf-8><title>Eta</title><p>$message</p>".toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + body.size + "\r\n" +
            "Cache-Control: no-store\r\nContent-Security-Policy: default-src 'none'\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply { write(header.toByteArray(Charsets.US_ASCII)); write(body); flush() }
    }

    override fun close() = server.close()
}
