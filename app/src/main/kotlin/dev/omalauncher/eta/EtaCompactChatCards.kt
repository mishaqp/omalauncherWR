package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaChatFocusSheet(
    choices: List<EtaChatFocusChoice>, selected: String?,
    onPick: (EtaChatFocus) -> Unit, onClose: () -> Unit,
) {
    EtaMobileSheet(stringResource(R.string.eta_chat_focus_title), onClose = onClose) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(choices, key = { it.focus.target ?: "" }) { option ->
                EtaPill(option.name ?: stringResource(R.string.eta_chat_capture_current), selected = option.focus.target == selected,
                    modifier = Modifier.fillMaxWidth()) { onPick(option.focus) }
            }
        }
    }
}

@Composable
internal fun EtaQuestionCard(approval: EtaLocalCodexEvent.Approval, onAnswer: (Map<Int, String>?) -> Unit) {
    val questionnaire = approval.question ?: return
    val colors = etaUi
    val header = stringResource(R.string.eta_chat_qwen_question)
    var open by rememberSaveable(approval.id) { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(colors.accentSoft)
            .border(1.dp, colors.outline, shape).clickable(role = Role.Button) { open = true }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        EtaMark(EtaIcon.Chat, colors.accent, Modifier.size(18.dp))
        Column(Modifier.weight(1f)) {
            EtaText(header, size = 12, strong = true)
            EtaText(questionnaire.questions.first().text, size = 14, maxLines = 2)
        }
        EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(12.dp))
    }
    if (open) EtaQuestionSheet(approval, onAnswer = { answer ->
        onAnswer(answer)
        if (answer == null) open = false
    }, onClose = { open = false })
}

private data class EtaQuestionDraft(val selected: Set<Int> = emptySet(), val text: String = "") {
    fun answer(question: EtaQuestion): String = (question.options.mapIndexedNotNull { i, option ->
        option.label.takeIf { i in selected }
    } + listOfNotNull(text.trim().takeIf(String::isNotEmpty))).joinToString(", ").etaTextPrefix(1000)
}

@Composable
private fun EtaQuestionSheet(
    approval: EtaLocalCodexEvent.Approval, onAnswer: (Map<Int, String>?) -> Unit, onClose: () -> Unit,
) {
    val questionnaire = approval.question ?: return
    val colors = etaUi
    var index by remember(approval.id) { mutableIntStateOf(0) }
    val drafts = remember(approval.id) { mutableStateMapOf<Int, EtaQuestionDraft>() }
    val question = questionnaire.questions[index]
    val draft = drafts[index] ?: EtaQuestionDraft()
    var writing by remember(index) { mutableStateOf(draft.text.isNotBlank() || question.options.isEmpty()) }
    val canReply = draft.answer(question).isNotBlank()
    val last = index == questionnaire.questions.lastIndex
    val header = stringResource(R.string.eta_chat_qwen_question)
    EtaMobileSheet(header, onClose = onClose, onBack = if (index > 0) ({ index-- }) else null) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                if (questionnaire.questions.size > 1) EtaText(
                    stringResource(R.string.eta_chat_question_count, index + 1, questionnaire.questions.size),
                    color = colors.secondary, size = 12, maxLines = 1,
                )
                EtaText(question.text, Modifier.padding(bottom = 4.dp), size = 15, strong = true)
            }
            items(question.options.size) { i ->
                val option = question.options[i]
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    EtaPill(option.label, selected = i in draft.selected, modifier = Modifier.fillMaxWidth()) {
                        val next = if (i in draft.selected) draft.selected - i
                            else if (question.multiple) draft.selected + i else setOf(i)
                        drafts[index] = draft.copy(selected = next, text = if (question.multiple) draft.text else "")
                        if (!question.multiple) writing = false
                    }
                    if (option.description.isNotBlank()) EtaText(option.description, Modifier.padding(horizontal = 6.dp),
                        color = colors.secondary, size = 12, maxLines = 2)
                }
            }
            item {
                if (writing) {
                    EtaField(draft.text, { drafts[index] = draft.copy(text = it.take(1000),
                        selected = if (question.multiple) draft.selected else emptySet()) },
                        stringResource(R.string.eta_chat_question_own))
                } else EtaPill(stringResource(R.string.eta_chat_question_own), onClick = { writing = true })
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            EtaPill(stringResource(R.string.eta_chat_question_skip), modifier = Modifier.weight(1f)) { onAnswer(null) }
            EtaPill(stringResource(if (last) R.string.voice_send else R.string.eta_chat_question_next),
                enabled = canReply, primary = true, modifier = Modifier.weight(1f)) {
                if (last) {
                    val answers = questionnaire.questions.indices.associateWith { key ->
                        drafts[key]?.answer(questionnaire.questions[key]).orEmpty()
                    }
                    if (questionnaire.answers(answers) != null) onAnswer(answers)
                } else index++
            }
        }
    }
}
