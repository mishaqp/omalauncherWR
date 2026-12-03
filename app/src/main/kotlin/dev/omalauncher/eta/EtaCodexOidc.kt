/*
 * Copyright © 2026 蛮吉 (Mangi-11). Adapted from Eta v4.0.0.
 * https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/agent/auth/OidcTokenVerifier.kt
 * SPDX-License-Identifier: GPL-3.0-only
 * Omalauncher Personal modification, 2026-12-03.
 */
package dev.omalauncher.eta

import java.io.IOException
import java.math.BigInteger
import java.net.URI
import java.net.URLDecoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_CODEX_ISSUER = "https://auth.openai.com"
internal const val ETA_CODEX_CLIENT = "app_EMoamEEZ73f0CkXaXp7hrann"
internal const val ETA_CODEX_PORT = 1455
internal const val ETA_CODEX_CALLBACK = "/auth/callback"

internal class EtaCodexAuthException(val code: String, message: String) : IOException(message)

internal fun etaCodexCallbackCode(target: String, state: String): String {
    fun invalid(): Nothing = throw EtaCodexAuthException("oauth_callback_invalid", "Codex returned an invalid login callback")
    val uri = runCatching { URI(target) }.getOrNull() ?: invalid()
    if (uri.isAbsolute || uri.rawAuthority != null || uri.rawFragment != null || uri.rawPath != ETA_CODEX_CALLBACK) invalid()
    val values = linkedMapOf<String, String>()
    fun decode(raw: String): String = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull() ?: invalid()
    for (field in (uri.rawQuery ?: invalid()).split('&')) {
        val name = decode(field.substringBefore('='))
        val value = decode(field.substringAfter('=', ""))
        if (values.put(name, value) != null) invalid()
    }
    val returnedState = values["state"] ?: invalid()
    if (!equalUtf8(state, returnedState)) invalid()
    values["iss"]?.let { if (it != ETA_CODEX_ISSUER) invalid() }
    if (values.containsKey("error")) throw EtaCodexAuthException("oauth_access_denied", "Codex sign-in was not authorized")
    return values["code"]?.takeIf { it.isNotBlank() && it.length <= 8192 && it.none(Char::isISOControl) } ?: invalid()
}

internal fun etaCodexVerifyIdentity(token: String, jwks: JSONObject, nonce: String?, nowMillis: Long): String {
    try {
        val parts = jwtParts(token)
        val header = decodedObject(parts[0])
        val keyId = header.getString("kid")
        require(keyId.isNotBlank() && keyId.length <= 256 && header.getString("alg") == "RS256")
        require(header.isNull("crit") || header.getJSONArray("crit").length() == 0)
        val keys = jwks.getJSONArray("keys")
        val matches = (0 until keys.length()).mapNotNull(keys::optJSONObject).filter { it.optString("kid") == keyId }
        val jwk = matches.single()
        require(jwk.getString("kty") == "RSA" && jwk.isNull("d"))
        require(jwk.isNull("use") || jwk.getString("use") == "sig")
        require(jwk.isNull("alg") || jwk.getString("alg") == "RS256")
        if (!jwk.isNull("key_ops")) {
            val operations = jwk.getJSONArray("key_ops")
            require(operations.length() == 0 || (0 until operations.length()).any { operations.getString(it) == "verify" })
        }
        val modulus = BigInteger(1, decodeUrl64(jwk.getString("n")))
        val exponent = BigInteger(1, decodeUrl64(jwk.getString("e")))
        require(modulus.bitLength() in 2048..8192 && exponent.bitLength() in 2..32 && exponent.testBit(0))
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent))
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initVerify(publicKey)
            update((parts[0] + "." + parts[1]).toByteArray(Charsets.US_ASCII))
        }
        require(signature.verify(decodeUrl64(parts[2])))
        val claims = decodedObject(parts[1])
        require(claims.getString("iss") == ETA_CODEX_ISSUER)
        val audiences = when (val value = claims.get("aud")) {
            is String -> listOf(value)
            is JSONArray -> (0 until value.length()).map(value::getString)
            else -> emptyList()
        }
        require(ETA_CODEX_CLIENT in audiences)
        if (audiences.size > 1 || !claims.isNull("azp")) require(claims.getString("azp") == ETA_CODEX_CLIENT)
        val now = nowMillis / 1000
        val expires = claims.getLong("exp")
        val issued = claims.getLong("iat")
        require(issued in 1 until expires && expires > now - 30 && issued <= now + 30)
        if (!claims.isNull("nbf")) require(claims.getLong("nbf") <= now + 30)
        if (nonce != null) require(equalUtf8(nonce, claims.getString("nonce")))
        return claims.getString("sub").also { require(it.isNotBlank() && it.length <= 512) }
    } catch (_: Exception) {
        throw EtaCodexAuthException("oidc_identity_invalid", "Codex account identity could not be verified")
    }
}

internal fun etaCodexAccountId(accessToken: String): String =
    try {
        val account = decodedObject(jwtParts(accessToken)[1]).getJSONObject("https://api.openai.com/auth").getString("chatgpt_account_id")
        require(account.matches(Regex("[a-zA-Z0-9_-]{1,512}")))
        account
    } catch (_: Exception) {
        throw EtaCodexAuthException("codex_account_missing", "Codex credentials do not contain the account ID")
    }

private fun jwtParts(token: String): List<String> {
    require(token.length in 10..65_536)
    return token.split('.', limit = 4).also { parts ->
        require(parts.size == 3 && parts.all { it.isNotEmpty() })
    }
}

private fun decodedObject(data: String) = JSONObject(String(decodeUrl64(data), Charsets.UTF_8))

private fun decodeUrl64(data: String): ByteArray = Base64.getUrlDecoder().decode(data)

private fun equalUtf8(left: String, right: String) = MessageDigest.isEqual(left.toByteArray(Charsets.UTF_8), right.toByteArray(Charsets.UTF_8))
