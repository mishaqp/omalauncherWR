package dev.omalauncher.eta

import org.json.JSONObject

internal const val ETA_PLAN = "eta_plan"

internal val etaPlanSpec by lazy {
    EtaToolSpec(ETA_PLAN,
        "Publish 1–40 short steps. Mark only verified work completed. User edits pending steps. Never grants permission.",
        JSONObject("""{"type":"object","additionalProperties":false,"properties":{
          "completed":{"type":"array","items":{"type":"string"}},
          "in_progress":{"type":"string"},
          "pending":{"type":"array","items":{"type":"string"}}}}"""))
}

private fun String.validStep() = isNotBlank() && length <= 240 && none(Char::isISOControl)

private fun JSONObject.planRows(): List<EtaPlanStep>? {
    if (!only("completed", "in_progress", "pending")) return null
    val rows = mutableListOf<EtaPlanStep>()
    fun append(label: Any?, status: EtaPlanStatus): Boolean {
        if (label !is String || !label.validStep() || rows.size == 40) return false
        rows += EtaPlanStep(label.trim(), status)
        return true
    }
    fun group(key: String, status: EtaPlanStatus): Boolean {
        if (!has(key)) return true
        val entries = optJSONArray(key) ?: return false
        return (0 until entries.length()).all { append(entries.opt(it), status) }
    }
    if (!group("completed", EtaPlanStatus.Done)) return null
    if (has("in_progress") && !append(opt("in_progress"), EtaPlanStatus.Active)) return null
    if (!group("pending", EtaPlanStatus.Pending)) return null
    return rows.takeIf { it.isNotEmpty() }
}

internal fun EtaApiControl.reportPlan(args: JSONObject): EtaToolResult {
    val rows = args.planRows() ?: return etaError("Expected 1-40 short steps with at most one in_progress.")
    if (blocked) return etaError("Plan superseded.")
    onPlan(EtaTurnPlan(rows))
    return EtaToolResult("Plan displayed.")
}

internal fun EtaTurnPlan.replacePending(text: List<String>): EtaTurnPlan? {
    if (outcome != null || steps.none { it.status == EtaPlanStatus.Pending }) return null
    if (text.any { !it.validStep() }) return null
    val fixed = steps.filterNot { it.status == EtaPlanStatus.Pending }
    if (fixed.size + text.size > 40) return null
    return copy(steps = fixed + text.map { EtaPlanStep(it.trim(), EtaPlanStatus.Pending) })
}

internal fun EtaTurnPlan.revisionText(hint: String, empty: String): String {
    val pending = steps.filter { it.status == EtaPlanStatus.Pending }
    if (pending.isEmpty()) return empty
    return buildString {
        append(hint)
        pending.forEachIndexed { index, step -> append('\n').append(index + 1).append(". ").append(step.text) }
    }
}

internal fun etaPlanCheckpoint(
    rows: List<EtaMessage>, requestIndex: Int, plan: EtaTurnPlan?, pending: EtaLocalSteerRequest?,
): List<EtaMessage> {
    if (rows.getOrNull(requestIndex)?.turnPlan != null) return rows
    val correction = rows.lastOrNull()?.takeIf { it.liveClarification }
    val current = pending?.takeIf { it.receiptId == correction?.requestId }?.revisedPlan ?: plan ?: return rows
    return placeEtaTurnPlan(rows, requestIndex, current.copy(outcome = EtaRunOutcome.Paused))
}
