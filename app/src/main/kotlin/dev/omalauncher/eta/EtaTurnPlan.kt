package dev.omalauncher.eta

import androidx.annotation.StringRes
import dev.omalauncher.R
import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaPlanStatus { Pending, Active, Done }

internal data class EtaPlanStep(val text: String, val status: EtaPlanStatus)

internal data class EtaPlanSelection(val index: Int, val text: String) {
    fun resolve(plan: EtaTurnPlan): Int? =
        if (plan.steps.getOrNull(index)?.text == text) index
        else plan.steps.indices.singleOrNull { plan.steps[it].text == text }
}

internal data class EtaTurnPlan(val steps: List<EtaPlanStep>, val outcome: EtaRunOutcome? = null) {
    val completedCount get() = steps.count { it.status == EtaPlanStatus.Done }
    val currentIndex get() = steps.indexOfFirst { it.status == EtaPlanStatus.Active }.takeIf { outcome == null && it >= 0 }

    @StringRes
    fun stepLabel(status: EtaPlanStatus): Int = when (status) {
        EtaPlanStatus.Done -> R.string.eta_chat_plan_done
        EtaPlanStatus.Active -> if (outcome == null) R.string.eta_chat_plan_now else R.string.eta_chat_plan_last
        EtaPlanStatus.Pending -> R.string.eta_plan_pending
    }

    fun selection(index: Int) = steps.getOrNull(index)?.let { EtaPlanSelection(index, it.text) }

    fun preview() = previewIndices().map(steps::get)

    fun previewIndices(): List<Int> {
        if (steps.size <= 3) return steps.indices.toList()
        val anchors = listOf(
            steps.indexOfLast { it.status == EtaPlanStatus.Done },
            steps.indexOfFirst { it.status == EtaPlanStatus.Active },
            steps.indexOfFirst { it.status == EtaPlanStatus.Pending },
        ).filter { it >= 0 }
        val fill = if (steps.all { it.status == EtaPlanStatus.Done }) steps.indices.reversed() else steps.indices
        return (anchors + fill).distinct().take(3).sorted()
    }
}

internal fun decodeEtaPlanSteps(entries: JSONArray?, labelKey: String, activeStatus: String): List<EtaPlanStep>? {
    if (entries == null || entries.length() > 40) return null
    val steps = ArrayList<EtaPlanStep>(entries.length())
    for (index in 0 until entries.length()) {
        val entry = entries.optJSONObject(index) ?: return null
        val text = (entry.opt(labelKey) as? String)?.etaTextPrefix(240)
            ?.map { if (it.isISOControl()) ' ' else it }?.joinToString("")?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val status = when (entry.opt("status")) {
            "pending" -> EtaPlanStatus.Pending
            activeStatus -> EtaPlanStatus.Active
            "completed" -> EtaPlanStatus.Done
            else -> return null
        }
        steps += EtaPlanStep(text, status)
    }
    return steps
}

internal fun placeEtaTurnPlan(rows: List<EtaMessage>, requestIndex: Int, plan: EtaTurnPlan?): List<EtaMessage> {
    val request = rows.getOrNull(requestIndex) ?: return rows
    val visible = plan?.takeIf { it.steps.isNotEmpty() }
    if (request.role != "user" || request.liveClarification || request.turnPlan == visible) return rows
    return rows.toMutableList().apply { set(requestIndex, request.copy(turnPlan = visible)) }
}

internal fun EtaTurnPlan.archiveJson(): JSONObject? {
    if (steps.isEmpty()) return null
    val ending = outcome ?: return null
    return JSONObject().put("outcome", ending.name).put("steps", JSONArray(steps.map { step ->
        JSONObject().put("text", step.text).put("status", when (step.status) {
            EtaPlanStatus.Pending -> "pending"
            EtaPlanStatus.Active -> "in_progress"
            EtaPlanStatus.Done -> "completed"
        })
    }))
}

internal fun decodeEtaTurnPlan(json: JSONObject?): EtaTurnPlan? {
    json ?: return null
    val outcome = EtaRunOutcome.entries.firstOrNull { it.name == json.opt("outcome") } ?: return null
    val steps = decodeEtaPlanSteps(json.optJSONArray("steps"), "text", "in_progress")?.takeIf { it.isNotEmpty() } ?: return null
    return EtaTurnPlan(steps, outcome)
}
