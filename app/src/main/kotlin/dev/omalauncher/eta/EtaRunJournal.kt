package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_RUN_JOURNAL_CARD_LIMIT = 32
private const val JOURNAL_NAME_LIMIT = 96
private const val JOURNAL_TEXT_LIMIT = 900

internal fun boundEtaRunJournal(cards: List<EtaToolCard>): List<EtaToolCard> =
    cards.takeLast(ETA_RUN_JOURNAL_CARD_LIMIT).mapNotNull { card ->
        val name = card.name.etaTextPrefix(JOURNAL_NAME_LIMIT).filterNot(Char::isISOControl).trim()
        if (name.isBlank()) null else EtaToolCard(name, card.status, card.text?.etaTextPrefix(JOURNAL_TEXT_LIMIT), category = card.category,
            commandLabel = card.commandLabel, durationMs = card.durationMs, toolId = EtaArchCheck.storedId(name, card.toolId))
    }

internal fun encodeEtaRunJournal(cards: List<EtaToolCard>): JSONArray = JSONArray(boundEtaRunJournal(cards).map { card ->
    JSONObject().put("name", card.name).put("status", card.status.name).put("text", card.text)
        .putOpt("category", card.category?.wire).putOpt("durationMs", card.durationMs).putOpt("archCheckId", card.toolId)
})

internal fun decodeEtaRunJournal(rows: JSONArray?): List<EtaToolCard> {
    if (rows == null) return emptyList()
    return boundEtaRunJournal((maxOf(0, rows.length() - ETA_RUN_JOURNAL_CARD_LIMIT) until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val name = row.opt("name") as? String ?: return@mapNotNull null
        val status = EtaToolStatus.entries.firstOrNull { it.name == row.opt("status") } ?: return@mapNotNull null
        EtaToolCard(name, status, row.opt("text") as? String, category = etaStoredToolCategory(row.opt("category")),
            toolId = EtaArchCheck.storedId(name, row.opt("archCheckId") as? String),
            durationMs = row.optLong("durationMs", -1L).takeIf { it >= 0L && status != EtaToolStatus.Running })
    })
}
