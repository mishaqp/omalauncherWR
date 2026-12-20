package dev.omalauncher.eta

import org.json.JSONObject

internal const val ETA_TOKENS = "_eta_tokens"

internal fun JSONObject.reportedTokens(): Long? {
    val usage = optJSONObject("usage") ?: return null
    fun count(name: String): Long? {
        val n = usage.opt(name) as? Number ?: return null
        return n.toLong().takeIf { it in 0..Int.MAX_VALUE.toLong() && it.toDouble() == n.toDouble() }
    }
    if (usage.has("total_tokens")) return count("total_tokens")
    val input = count("prompt_tokens") ?: count("input_tokens") ?: return null
    val output = count("completion_tokens") ?: count("output_tokens") ?: return null
    return input + output
}
