package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.ToolCall
import java.net.URI
import org.json.JSONException
import org.json.JSONObject

internal enum class EtaAnswerSourceKind { Citation, File, Link }

internal data class EtaAnswerSource(val kind: EtaAnswerSourceKind, val value: String)

private const val SOURCE_LIMIT = 48

private fun validSource(value: String, kind: EtaAnswerSourceKind): Boolean {
    if (value.isBlank() || value.length > 2048 || value.any { it.isISOControl() || it.category == CharCategory.FORMAT }) return false
    if (kind == EtaAnswerSourceKind.File) return true
    val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return false }
    return uri.scheme?.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null
}

private fun MutableSet<EtaAnswerSource>.source(kind: EtaAnswerSourceKind, raw: Any?) {
    val value = raw as? String ?: return
    if (size < SOURCE_LIMIT && validSource(value, kind)) add(EtaAnswerSource(kind, value))
}

private fun MutableSet<EtaAnswerSource>.citations(message: JSONObject) {
    val output = message.optJSONArray(ETA_CODEX_OUTPUT) ?: return
    for (i in 0 until minOf(output.length(), 128)) {
        val item = output.optJSONObject(i) ?: continue
        if (item.opt("type") != "message" || item.opt("role") != "assistant") continue
        val parts = item.optJSONArray("content") ?: continue
        for (j in 0 until minOf(parts.length(), 128)) {
            val part = parts.optJSONObject(j) ?: continue
            if (part.opt("type") != "output_text") continue
            val refs = part.optJSONArray("annotations") ?: continue
            for (k in 0 until minOf(refs.length(), SOURCE_LIMIT)) {
                val ref = refs.optJSONObject(k) ?: continue
                if (ref.opt("type") == "url_citation") source(EtaAnswerSourceKind.Citation, ref.opt("url"))
            }
        }
    }
}

private fun MutableSet<EtaAnswerSource>.readFiles(call: ToolCall, result: JSONObject) {
    val args = JSONObject(call.argumentsJson)
    fun path(raw: Any?) {
        val name = raw as? String ?: return
        val cwd = (args.opt("cwd") as? String)?.takeIf(String::isNotBlank)
        source(EtaAnswerSourceKind.File, if (cwd == null || name.startsWith('/')) name else cwd.trimEnd('/') + "/" + name)
    }
    if (call.name == "arch_read_files") {
        val paths = args.optJSONArray("paths") ?: return
        val rows = result.optJSONObject("result")?.optJSONArray("files") ?: return
        for (i in 0 until minOf(rows.length(), paths.length(), 6)) {
            val file = rows.optJSONObject(i) ?: continue
            if (file.opt("ok") == true && file.opt("path") == paths.opt(i)) path(file.opt("path"))
        }
    } else if (result.opt("ok") == true) {
        if (call.name == "owl_read") source(EtaAnswerSourceKind.File, args.opt("file")) else path(args.opt("path"))
    }
}

internal class EtaSourceHistory(private val rows: List<EtaMessage>) {
    fun collect(visible: List<EtaMessage>): Map<Int, List<EtaAnswerSource>> {
        val answers = visible.indices.filter { visible[it].role == "assistant" }.iterator()
        val sources = mutableMapOf<Int, List<EtaAnswerSource>>()
        val reads = linkedSetOf<EtaAnswerSource>()
        var request: EtaMessage? = null
        var calls = emptyList<ToolCall>()
        for (row in rows) {
            when (row.role) {
                "user" -> {
                    request = null
                    calls = emptyList()
                    if (!row.liveClarification) reads.clear()
                }
                "assistant" -> {
                    calls = emptyList()
                    request = row
                    val refs = linkedSetOf<EtaAnswerSource>()
                    row.providerMessage?.takeIf { "tool_calls" in it || ETA_CODEX_OUTPUT in it }?.let { raw ->
                        try {
                            val wire = JSONObject(raw)
                            if (row.providerOrigin == EtaProviderId.CODEX) refs.citations(wire)
                            val parsed = AgentConversationCodec.parseToolCalls(wire)
                            if (parsed.distinctBy { it.id }.size == parsed.size) calls = parsed
                        } catch (_: JSONException) {
                        } catch (_: IllegalArgumentException) {
                        }
                    }
                    if (row.text.isNotBlank()) {
                        if (!answers.hasNext()) return emptyMap()
                        val index = answers.next()
                        if (visible[index].text != row.text) return emptyMap()
                        if (refs.isNotEmpty() || reads.isNotEmpty()) sources[index] = (refs + reads).take(SOURCE_LIMIT)
                    }
                }
                "tool" -> {
                    val raw = row.providerMessage ?: continue
                    val call = calls.firstOrNull() ?: continue
                    calls = calls.drop(1)
                    if (call.name !in setOf("arch_read_file", "arch_read_files", "owl_read")) continue
                    if (request?.providerOrigin == null || request.providerOrigin != row.providerOrigin ||
                        request.providerProfileKey != row.providerProfileKey) continue
                    try {
                        val wire = JSONObject(raw)
                        if (wire.opt("tool_call_id") == call.id && wire.opt("content") == row.text) reads.readFiles(call, JSONObject(row.text))
                    } catch (_: JSONException) {
                    }
                }
            }
        }
        return if (answers.hasNext()) emptyMap() else sources
    }
}

internal fun etaAnswerSources(evidence: List<EtaAnswerSource>, markdown: List<EtaMd>): List<EtaAnswerSource> {
    val values = evidence.toMutableSet()
    val cited = values.filter { it.kind == EtaAnswerSourceKind.Citation }.mapTo(hashSetOf()) { it.value }
    fun links(text: EtaRich) {
        for (span in text.marks) {
            if (values.size >= SOURCE_LIMIT) return
            if (span.kind == EtaMdMark.Link && span.url !in cited) values.source(EtaAnswerSourceKind.Link, span.url)
        }
    }
    fun collect(blocks: List<EtaMd>) {
        for (block in blocks) when (block) {
            is EtaMd.Paragraph -> links(block.body)
            is EtaMd.Heading -> links(block.body)
            is EtaMd.Items -> block.items.forEach { collect(it.blocks) }
            is EtaMd.Quote -> collect(block.blocks)
            is EtaMd.Table -> block.rows.forEach { it.forEach(::links) }
            is EtaMd.Code, EtaMd.Rule -> Unit
        }
    }
    collect(markdown)
    return values.toList()
}

internal fun etaMemoryExcerpt(rows: List<EtaMessage>, selected: Set<Int>) = rows.indices.filter { index ->
    val row = rows[index]
    index in selected && row.role in setOf("user", "assistant") && row.text.isNotBlank()
}.joinToString("\n\n") { rows[it].text }

internal fun etaAppendMemory(previous: String, excerpt: String): String? {
    if (excerpt.isBlank()) return null
    val combined = if (previous.isEmpty()) excerpt else "$previous\n\n$excerpt"
    return combined.takeIf(::etaProjectMemoryTextValid)
}
