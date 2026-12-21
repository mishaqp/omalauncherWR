package dev.omalauncher.eta

import org.json.JSONObject

internal data class EtaWorkshopUsage(
    val requests: Int = 0,
    val reports: Int = 0,
    val tokens: Long = 0,
    val breakdown: EtaTokenBreakdown? = null,
) {
    operator fun plus(other: EtaWorkshopUsage): EtaWorkshopUsage {
        if (other.requests > Int.MAX_VALUE - requests) return this
        val counts = when {
            reports == 0 -> other.breakdown
            other.reports == 0 -> breakdown
            breakdown != null && other.breakdown != null -> breakdown + other.breakdown
            else -> null
        }
        return EtaWorkshopUsage(requests + other.requests, reports + other.reports, tokens + other.tokens, counts)
    }

    fun encode(): JSONObject? = if (requests == 0) null else JSONObject()
        .put("requests", requests).put("reports", reports).put("tokens", tokens)
        .putOpt("input", breakdown?.input).putOpt("output", breakdown?.output).putOpt("cached", breakdown?.cached)

    companion object {
        fun decode(data: JSONObject?): EtaWorkshopUsage {
            val requests = data?.count("requests")?.toInt() ?: return EtaWorkshopUsage()
            val reports = data.count("reports", requests.toLong())?.toInt() ?: return EtaWorkshopUsage()
            val limit = reports.toLong() * Int.MAX_VALUE
            val tokens = data.count("tokens", limit * 2) ?: return EtaWorkshopUsage()
            val input = data.count("input", limit)
            val output = data.count("output", limit)
            val counts = if (reports > 0 && input != null && output != null && input + output <= tokens)
                EtaTokenBreakdown(input, output, data.count("cached", input)) else null
            return EtaWorkshopUsage(requests, reports, tokens, counts)
        }
    }
}

private fun JSONObject.count(key: String, max: Long = Int.MAX_VALUE.toLong()): Long? {
    val value = when (val raw = opt(key)) {
        is Long -> raw
        is Int -> raw.toLong()
        else -> return null
    }
    return value.takeIf { it in 0..max }
}

internal class EtaWorkshopUsageMeter(private val onReport: ((EtaWorkshopUsage) -> Unit)? = null) {
    @Volatile
    var usage = EtaWorkshopUsage()
        private set(value) {
            if (value == field) return
            field = value
            if (value.reports > 0) onReport?.invoke(value)
        }

    fun response(total: Long?, counts: EtaTokenBreakdown?) {
        usage += if (total == null) EtaWorkshopUsage(requests = 1)
        else EtaWorkshopUsage(1, 1, total, counts?.takeIf { it.input + it.output <= total })
    }

    fun sent() {
        if (usage.requests == 0) usage = EtaWorkshopUsage(requests = 1)
    }

    fun snapshot(data: JSONObject) {
        val input = data.count("inputTokens")
        val output = data.count("outputTokens")
        val counts = if (input != null && output != null) EtaTokenBreakdown(input, output,
            data.count("cachedInputTokens", input) ?: data.count("cachedReadTokens", input)) else null
        val total = when {
            data.has("totalTokens") -> data.count("totalTokens") ?: return
            counts != null -> counts.input + counts.output
            else -> return
        }
        if (total < usage.tokens || total == usage.tokens && usage.breakdown != null && counts == null) return
        usage = EtaWorkshopUsage(1, 1, total, counts?.takeIf { it.input + it.output <= total })
    }
}

internal suspend fun <T> trackEtaWorkshopUsage(
    record: suspend (EtaWorkshopUsage) -> Unit, request: suspend (EtaWorkshopUsageMeter) -> T,
): T {
    val meter = EtaWorkshopUsageMeter()
    try {
        return request(meter)
    } finally {
        if (meter.usage.requests > 0) record(meter.usage)
    }
}
