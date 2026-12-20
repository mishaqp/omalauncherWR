package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal data class EtaTaskRecord(
    val sessionId: String,
    val target: String?,
    val owner: String,
    val turn: String,
    val created: Long,
    val outcome: EtaRunOutcome? = null,
    val duration: Long = 0,
    val repeatable: Boolean = false,
    val proof: EtaCompletionProof? = null,
) {
    fun json() = JSONObject().put("session", sessionId).put("target", target).put("owner", owner)
        .put("turn", turn).put("created", created).put("outcome", outcome?.name).put("duration", duration).put("redraft", repeatable)
        .put("proof", proof?.json())
}

internal fun etaTaskArchive(rows: List<EtaTaskRecord>): String = JSONArray(rows.map { it.json() }).toString()

internal fun restoreEtaTasks(data: String?): List<EtaTaskRecord> {
    if (data.isNullOrEmpty() || data.length > 512 * 1024) return emptyList()
    val array = runCatching { JSONArray(data) }.getOrNull() ?: return emptyList()
    return (0 until minOf(array.length(), 512)).mapNotNull { i ->
        val item = array.optJSONObject(i) ?: return@mapNotNull null
        val session = (item.opt("session") as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val turn = (item.opt("turn") as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val owner = (item.opt("owner") as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val outcome = EtaRunOutcome.entries.firstOrNull { it.name == item.opt("outcome") } ?: EtaRunOutcome.Paused
        EtaTaskRecord(session, item.opt("target") as? String, owner, turn, item.optLong("created"), outcome,
            item.optLong("duration").coerceAtLeast(0), item.optBoolean("redraft"), EtaCompletionProof.read(item.optJSONObject("proof")))
    }.distinctBy { it.turn }
}

internal fun etaRememberTask(records: List<EtaTaskRecord>, result: EtaTaskRecord): List<EtaTaskRecord> {
    val others = records.filter { it.turn != result.turn }
    return listOf(result) + others.filter { it.outcome == null } + others.filter { it.outcome != null }.take(if (result.outcome == null) 64 else 63)
}

internal fun etaRepeatDraft(rows: List<EtaMessage>, turn: String): EtaDraft? =
    rows.lastOrNull { it.artifactTurnId == turn && it.role == "user" && !it.liveClarification && !it.recoveryContinuation }
        ?.takeIf { it.text.isNotBlank() && it.attachmentNames.isEmpty() && it.imageAttachmentNames.isEmpty() && it.quote == null }
        ?.let { EtaDraft(it.text, referenceOverride = false) }
