package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal class EtaCodexInput private constructor(
    val blocking: Boolean,
    val questionnaire: EtaQuestionnaire,
    private val ids: List<String>,
    private val custom: List<Boolean>,
) {
    fun allowsText(index: Int) = custom[index]

    fun response(answers: Map<Int, String>?): JSONObject? {
        val mapped = JSONObject()
        if (answers != null) {
            val validated = questionnaire.answers(answers) ?: return null
            for ((index, id) in ids.withIndex()) {
                val answer = validated.getString(index.toString())
                if (!custom[index] && questionnaire.questions[index].options.none { it.label == answer }) return null
                mapped.put(id, JSONObject().put("answers", JSONArray().put(answer)))
            }
        }
        return JSONObject().put("answers", mapped)
    }

    companion object {
        private fun String.valid(limit: Int) = isNotBlank() && length <= limit &&
            none { it.isISOControl() && it !in "\n\t" || it.category == CharCategory.FORMAT }

        fun decode(params: JSONObject): EtaCodexInput? {
            val blocking = if (params.isNull("isBlocking")) true else params.opt("isBlocking") as? Boolean ?: return null
            val rows = params.optJSONArray("questions") ?: return null
            if (rows.length() !in 1..8) return null
            val ids = mutableListOf<String>()
            val custom = mutableListOf<Boolean>()
            val questions = List(rows.length()) { index ->
                val row = rows.optJSONObject(index) ?: return null
                if (!row.isNull("isSecret") && row.opt("isSecret") != false) return null
                val id = row.opt("id") as? String ?: return null
                if (id in ids || !id.valid(128) || id.any(Char::isISOControl)) return null
                ids += id
                val text = row.opt("question") as? String ?: return null
                if (!text.valid(2000)) return null
                val title = (row.opt("header") as? String)?.takeIf { it.valid(120) && it != text }
                val options = if (row.isNull("options")) JSONArray() else row.optJSONArray("options") ?: return null
                if (options.length() > 12) return null
                val choices = List(options.length()) { pos ->
                    val choice = options.optJSONObject(pos) ?: return null
                    val label = choice.opt("label") as? String ?: return null
                    if (!label.valid(250) || label != label.trim()) return null
                    val detail = (choice.opt("description") as? String).orEmpty()
                    if (detail.isNotEmpty() && !detail.valid(800)) return null
                    EtaQuestionOption(label, detail)
                }
                if (choices.distinctBy { it.label }.size != choices.size) return null
                custom += choices.isEmpty() || row.opt("isOther") == true
                EtaQuestion(if (title == null) text else "$title\n$text", choices, multiple = false)
            }
            return EtaCodexInput(blocking, EtaQuestionnaire(questions), ids, custom)
        }
    }
}
