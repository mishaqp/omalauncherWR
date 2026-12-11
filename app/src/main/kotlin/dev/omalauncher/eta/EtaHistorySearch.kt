package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.CancellationException

internal const val ETA_HISTORY_QUERY_LIMIT = 128
internal const val ETA_HISTORY_HIT_LIMIT = 40
internal const val ETA_GENERAL_HISTORY_NAME = "history.bin"
private const val HITS_PER_CONVERSATION = 6
private const val SNIPPET_LENGTH = 152
private const val SNIPPET_LEAD = 22
private val historyNamePattern = Regex("history(?:-[0-9a-f]{64})?\\.bin")
private val historyFilePattern = Regex("(?:index-)?(${historyNamePattern.pattern})(?:\\.bak)?")

internal enum class EtaHistoryMatch { Message, Attachment, Tool, Title }

internal data class EtaHistoryScope(val historyName: String, val target: String?)

internal data class EtaHistoryHit(
    val target: String?,
    val conversationId: String,
    val messageIndex: Int,
    val title: String,
    val snippet: String,
    val snippetMatch: IntRange,
    val scopeName: String,
    val revision: String,
    val messageKey: String,
    val kind: EtaHistoryMatch,
    val toolIndex: Int? = null,
) {
    val historicalOnly: Boolean get() = target == null && scopeName != ETA_GENERAL_HISTORY_NAME
}

internal data class EtaHistorySearchConversation(
    val conversation: EtaConversationSummary,
    val revision: String,
    val messages: List<EtaMessage>,
)

internal data class EtaHistoricalSearchTranscript(val messages: List<EtaMessage>, val messageIndex: Int)

internal fun etaHistoryName(target: String?): String = target?.let { "history-${sha256Hex(it.toByteArray())}.bin" }
    ?: ETA_GENERAL_HISTORY_NAME

internal fun etaHistoryNameValid(name: String): Boolean = historyNamePattern.matches(name)

internal fun etaHistoryScopes(
    filenames: Iterable<String>,
    knownTargets: Collection<String>,
    preferredHistoryName: String = ETA_GENERAL_HISTORY_NAME,
): List<EtaHistoryScope> {
    val targets = knownTargets.associateBy(::etaHistoryName)
    return filenames.mapNotNull { historyFilePattern.matchEntire(it)?.groupValues?.get(1) }.distinct()
        .sortedWith(compareBy<String> {
            when {
                it == preferredHistoryName -> 0
                it == ETA_GENERAL_HISTORY_NAME -> 1
                it in targets -> 2
                else -> 3
            }
        }.thenBy { it })
        .map { EtaHistoryScope(it, targets[it]) }
}

internal fun etaHistoryQuery(raw: String): String = etaSearchText(raw.etaTextPrefix(ETA_HISTORY_QUERY_LIMIT))

internal fun etaHistorySummaryMatches(summary: EtaConversationSummary, label: String, query: String): Boolean =
    query.isNotEmpty() && listOf(label, summary.title, summary.preview).any { etaSearchText(it).contains(query, ignoreCase = true) }

internal fun etaHistorySummaryCandidates(
    conversations: List<EtaConversationSummary>, scopeName: String, hits: List<EtaHistoryHit>?,
): List<EtaConversationSummary> {
    if (hits.isNullOrEmpty()) return conversations
    val matched = hits.filter { it.scopeName == scopeName }.mapTo(hashSetOf(), EtaHistoryHit::conversationId)
    return conversations.filterNot { it.id in matched }
}

private fun etaSearchText(raw: String): String = buildString {
    var pendingSpace = false
    for (char in raw) {
        when {
            char.isWhitespace() -> pendingSpace = isNotEmpty()
            char.isISOControl() -> Unit
            else -> {
                if (pendingSpace) append(' ')
                pendingSpace = false
                append(char)
            }
        }
    }
}

private data class EtaSearchSnippet(val text: String, val match: IntRange, val kind: EtaHistoryMatch, val toolIndex: Int? = null)

private fun etaSearchSnippet(raw: String, query: String, kind: EtaHistoryMatch, toolIndex: Int? = null): EtaSearchSnippet? {
    val text = etaSearchText(raw)
    val matchStart = text.indexOf(query, ignoreCase = true)
    if (matchStart < 0) return null
    val matchEnd = matchStart + query.length
    var start = maxOf(0, matchStart - SNIPPET_LEAD)
    if (start > 0 && text[start].isLowSurrogate() && text[start - 1].isHighSurrogate()) start--
    var end = minOf(text.length, start + SNIPPET_LENGTH)
    if (text[end - 1].isHighSurrogate()) end--
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < text.length) "…" else ""
    val visible = text.substring(start, end).trimEnd()
    return EtaSearchSnippet(prefix + visible + suffix,
        (prefix.length + matchStart - start) until (prefix.length + matchEnd - start), kind, toolIndex)
}

private fun etaSearchMessage(message: EtaMessage, query: String): EtaSearchSnippet? {
    etaSearchSnippet(message.text, query, EtaHistoryMatch.Message)?.let { return it }
    for (name in message.attachmentNames) {
        etaSearchSnippet(name, query, EtaHistoryMatch.Attachment)?.let { return it }
    }
    for ((index, tool) in message.journal.withIndex()) {
        etaSearchSnippet(tool.name, query, EtaHistoryMatch.Tool, index)?.let { return it }
        tool.text?.let { etaSearchSnippet(it, query, EtaHistoryMatch.Tool, index) }?.let { return it }
    }
    return null
}

internal fun etaHistoryMessageKey(row: EtaMessage): String = sha256Hex(buildString {
    fun part(value: String?) {
        append(value?.length ?: -1).append(':')
        if (value != null) append(value)
    }
    part(row.role)
    part(row.text)
    part(row.imageSetId)
    append(row.attachmentNames.size).append(':')
    row.attachmentNames.forEach(::part)
    append(row.imageAttachmentNames.size).append(':')
    row.imageAttachmentNames.forEach(::part)
    append(row.journal.size).append(':')
    for (tool in row.journal) {
        part(tool.name)
        part(tool.status.name)
        part(tool.text)
    }
}.encodeToByteArray())

internal fun etaHistoryMessageIndex(hit: EtaHistoryHit, messages: List<EtaMessage>): Int? =
    etaHistoryMessageIndex(hit.messageIndex, hit.messageKey, messages)

internal fun etaHistoryMessageIndex(savedIndex: Int, messageKey: String, messages: List<EtaMessage>): Int? {
    fun matches(index: Int) = messages.getOrNull(index)?.let(::etaHistoryMessageKey) == messageKey
    if (matches(savedIndex)) return savedIndex
    var match: Int? = null
    for (index in messages.indices) {
        if (!matches(index)) continue
        if (match != null) return null
        match = index
    }
    return match
}

internal fun searchEtaHistory(
    rawQuery: String,
    scopes: List<EtaHistoryScope>,
    archive: (EtaHistoryScope) -> EtaConversationArchive,
    checkActive: () -> Unit,
): List<EtaHistoryHit> {
    val query = etaHistoryQuery(rawQuery)
    if (query.isEmpty()) return emptyList()
    val scopeMatches = mutableListOf<List<EtaHistoryHit>>()
    for (scope in scopes) {
        checkActive()
        val hits = mutableListOf<EtaHistoryHit>()
        for ((conversation, revision, messages) in archive(scope).searchConversations(checkActive)) {
            val title = etaSearchText(conversation.title.etaTextPrefix(100))
            fun hit(index: Int, snippet: EtaSearchSnippet) = EtaHistoryHit(scope.target, conversation.id, index,
                title, snippet.text, snippet.match, scope.historyName, revision, etaHistoryMessageKey(messages[index]),
                snippet.kind, snippet.toolIndex)
            val start = hits.size
            for (index in messages.indices.reversed()) {
                checkActive()
                val snippet = etaSearchMessage(messages[index], query) ?: continue
                hits += hit(index, snippet)
                if (hits.size == ETA_HISTORY_HIT_LIMIT || hits.size - start == HITS_PER_CONVERSATION) break
            }
            if (hits.size == start && messages.isNotEmpty()) {
                etaSearchSnippet(title, query, EtaHistoryMatch.Title)?.let { snippet ->
                    hits += hit(messages.indexOfFirst { it.role == "user" }.coerceAtLeast(0), snippet)
                }
            }
            if (hits.size == ETA_HISTORY_HIT_LIMIT) break
        }
        if (hits.isNotEmpty()) scopeMatches += hits
        if (scopeMatches.size == ETA_HISTORY_HIT_LIMIT) break
    }
    return buildList {
        for (index in 0 until ETA_HISTORY_HIT_LIMIT) {
            for (hits in scopeMatches) {
                hits.getOrNull(index)?.let(::add)
                if (size == ETA_HISTORY_HIT_LIMIT) return@buildList
            }
        }
    }
}

internal fun <T> etaTryReadHistory(read: () -> T): T? = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
