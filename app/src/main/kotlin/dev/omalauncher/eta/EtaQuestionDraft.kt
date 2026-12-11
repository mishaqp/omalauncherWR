package dev.omalauncher.eta

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue

internal const val ETA_QUESTION_ANSWER_LIMIT = 1000
internal enum class EtaQuestionIssue { Blank, ContainsKey, TooLong }

internal class EtaQuestionForm {
    var index by mutableIntStateOf(0)
    val drafts = mutableStateMapOf<Int, EtaQuestionDraft>()
}

internal data class EtaQuestionDraft(
    val selected: Set<Int> = emptySet(),
    val text: String = "",
    val writing: Boolean = false,
) {
    fun toggle(question: EtaQuestion, index: Int): EtaQuestionDraft {
        val next = when {
            index in selected -> selected - index
            question.multiple -> selected + index
            else -> setOf(index)
        }
        return if (question.multiple) copy(selected = next) else EtaQuestionDraft(selected = next)
    }

    fun write(question: EtaQuestion) = copy(writing = true, selected = if (question.multiple) selected else emptySet())

    fun answer(question: EtaQuestion): String {
        val typed = text.replace("\r\n", "\n").replace('\r', '\n')
            .filterNot { it.isISOControl() && it !in "\n\t" }.trim()
        val choices = question.options.mapIndexedNotNull { i, option -> option.label.takeIf { i in selected } }
        return (choices + listOfNotNull(typed.takeIf(String::isNotEmpty))).joinToString(", ")
    }

    fun issue(question: EtaQuestion, credentials: List<EtaConfig>): EtaQuestionIssue? {
        val answer = answer(question)
        return when {
            answer.isBlank() -> EtaQuestionIssue.Blank
            answer.length > ETA_QUESTION_ANSWER_LIMIT -> EtaQuestionIssue.TooLong
            credentials.any { it.hasSecretIn(answer) } -> EtaQuestionIssue.ContainsKey
            else -> null
        }
    }
}
