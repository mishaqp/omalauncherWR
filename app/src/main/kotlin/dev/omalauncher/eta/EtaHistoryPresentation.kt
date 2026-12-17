package dev.omalauncher.eta

import dev.omalauncher.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal enum class EtaHistoryGroup(val label: Int) {
    Pinned(R.string.eta_chat_drawer_pinned),
    Drafts(R.string.eta_history_drafts),
    Today(R.string.eta_history_today),
    Yesterday(R.string.eta_history_yesterday),
    Week(R.string.eta_history_week),
    Earlier(R.string.eta_history_earlier),
    Undated(R.string.eta_chat_drawer_recent),
}

internal fun etaHistoryGroup(row: EtaConversationSummary, today: LocalDate, zone: ZoneId): EtaHistoryGroup {
    if (row.pinned) return EtaHistoryGroup.Pinned
    if (row.updatedAt <= 0) return if (row.title.isBlank()) EtaHistoryGroup.Drafts else EtaHistoryGroup.Undated
    val day = Instant.ofEpochMilli(row.updatedAt).atZone(zone).toLocalDate()
    return when (today.toEpochDay() - day.toEpochDay()) {
        0L -> EtaHistoryGroup.Today
        1L -> EtaHistoryGroup.Yesterday
        in 2L..6L -> EtaHistoryGroup.Week
        in 7L..Long.MAX_VALUE -> EtaHistoryGroup.Earlier
        else -> EtaHistoryGroup.Undated
    }
}

private val fences = Regex("""(?m)^[ \t]*(?:```|~~~)[^\n]*""")
private val headings = Regex("""(?m)^[ \t]*(?:(?:#{1,6}|>+|[-*+]|\d{1,3}[.)])\s+)+(?:\[[xX ]\]\s+)?""")
private val links = Regex("""!?\[([^\]\n]+)\]\([^\n)]*\)?""")
private val emphasis = Regex("""(\*\*|~~|(?<!\w)__(?!\s)|(?<!\w)\*|(?<!\w)_)([^\n]+?)\1(?!\w)""")
private val whitespace = Regex("""\s+""")
private val directionOverrides = Regex("""[\u202A-\u202E\u2066-\u2069]""")

internal fun etaHistoryPlainText(raw: String): String {
    val lines = raw.etaTextPrefix(256).replace(fences, "").replace(headings, "").replace(links, "$1")
    return lines.replace(emphasis, "$2").replace("`", "").replace("**", "").replace("~~", "")
        .replace(whitespace, " ").trim()
}

internal fun etaHistoryNameInput(text: String): String =
    text.etaTextPrefix(200).replace(whitespace, " ").replace(directionOverrides, "")
        .filterNot(Char::isISOControl).trim().etaTextPrefix(80)

internal fun etaHistoryShortTitle(raw: String): String {
    val line = etaHistoryPlainText(raw).substringBefore(". ").trimEnd('.', ':', ';')
    if (line.length <= 56) return line
    val prefix = line.etaTextPrefix(55)
    return (prefix.substringBeforeLast(' ').takeIf { it.length >= 35 } ?: prefix).trimEnd() + "…"
}
