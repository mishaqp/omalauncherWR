package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal data class EtaQuestionOption(val label: String, val description: String)
internal data class EtaQuestion(val text: String, val options: List<EtaQuestionOption>, val multiple: Boolean)

internal data class EtaQuestionnaire(val questions: List<EtaQuestion>) {
    fun answers(values: Map<Int, String>): JSONObject? {
        if (values.keys != questions.indices.toSet()) return null
        val result = JSONObject()
        for ((index, answer) in values) {
            val text = answer.trim()
            if (text.isEmpty() || text.length > ETA_QUESTION_ANSWER_LIMIT || text.any { it.isISOControl() && it !in "\n\t" }) return null
            result.put(index.toString(), text)
        }
        return result
    }
}

private val legacyTitle = Regex("Ask user [1-4] questions?", RegexOption.IGNORE_CASE)

internal fun etaQwenQuestionnaire(tool: JSONObject?): EtaQuestionnaire? {
    if (tool == null || tool.optString("kind") !in setOf("", "other", "think")) return null
    val raw = tool.optJSONObject("rawInput")
    val meta = tool.optJSONObject("_meta")
    val name = (meta?.opt("toolName") as? String).orEmpty().lowercase(Locale.ROOT).replace("_", "")
    val interaction = meta?.optString("qwenInteractionKind").orEmpty()
    if (name.isNotEmpty() && name != "askuserquestion") return null
    if (interaction.isNotEmpty() && interaction != "user_question") return null
    if (name.isEmpty() && interaction.isEmpty() && !legacyTitle.matches(tool.optString("title"))) return null
    if (tool.optJSONArray("locations")?.length()?.let { it > 0 } == true ||
        tool.optJSONArray("content")?.let { items ->
            (0 until items.length()).any { items.optJSONObject(it)?.optString("type") != "content" }
        } == true ||
        raw?.keys()?.asSequence()?.any { it !in setOf("questions", "metadata") } == true
    ) return null
    val questions = raw?.optJSONArray("questions") ?: meta?.optJSONArray("qwenQuestions") ?: return null
    if (questions.length() !in 1..4) return null
    val values = (0 until questions.length()).map { index ->
        val row = questions.optJSONObject(index) ?: return null
        val text = row.safeQuestionText("question", 700) ?: return null
        val options = row.optJSONArray("options") ?: JSONArray()
        if (options.length() > 6) return null
        val available = (0 until options.length()).map { i ->
            val option = options.optJSONObject(i) ?: return null
            val label = option.safeQuestionText("label", 180) ?: return null
            val detail = option.safeQuestionText("description", 360).orEmpty()
            EtaQuestionOption(label, detail)
        }
        if (available.distinctBy(EtaQuestionOption::label).size != available.size) return null
        EtaQuestion(text, available, row.opt("multiSelect") == true)
    }
    return EtaQuestionnaire(values)
}

private fun JSONObject.safeQuestionText(key: String, limit: Int): String? =
    (opt(key) as? String)?.trim()?.takeIf { it.length in 1..limit && it.none { c -> c.isISOControl() && c !in "\n\t" } }
