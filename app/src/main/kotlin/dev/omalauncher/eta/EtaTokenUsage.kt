package dev.omalauncher.eta

import org.json.JSONObject

internal const val ETA_TOKENS = "_eta_tokens"
internal const val ETA_USAGE = "_eta_usage"

private fun JSONObject.count(name: String): Long? {
    val n = opt(name) as? Number ?: return null
    return n.toLong().takeIf { it in 0..Int.MAX_VALUE.toLong() && it.toDouble() == n.toDouble() }
}

internal data class EtaTokenBreakdown(val input: Long, val output: Long, val cached: Long?) {
    operator fun plus(other: EtaTokenBreakdown) = EtaTokenBreakdown(input + other.input, output + other.output,
        if (cached == null || other.cached == null) null else cached + other.cached)

    fun encode(): JSONObject = JSONObject().put("input_tokens", input).put("output_tokens", output).apply {
        if (cached != null) put("input_tokens_details", JSONObject().put("cached_tokens", cached))
    }
}

internal fun JSONObject.tokenBreakdown(): EtaTokenBreakdown? {
    val usage = optJSONObject("usage") ?: optJSONObject(ETA_USAGE) ?: return null
    val input = usage.count("prompt_tokens") ?: usage.count("input_tokens") ?: return null
    val output = usage.count("completion_tokens") ?: usage.count("output_tokens") ?: return null
    if (usage.has("total_tokens")) {
        val total = usage.count("total_tokens") ?: return null
        if (input + output > total) return null
    }
    val details = usage.optJSONObject("prompt_tokens_details") ?: usage.optJSONObject("input_tokens_details")
    val cached = details?.count("cached_tokens") ?: usage.count("prompt_cache_hit_tokens")
    return EtaTokenBreakdown(input, output, cached?.takeIf { it <= input })
}

internal fun JSONObject.reportedTokens(): Long? {
    val usage = optJSONObject("usage") ?: return null
    if (usage.has("total_tokens")) return usage.count("total_tokens")
    return tokenBreakdown()?.let { it.input + it.output }
}
