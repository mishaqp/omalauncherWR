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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
internal fun EtaQuestionCard(
    approval: EtaLocalCodexEvent.Approval, form: EtaQuestionForm, credentials: List<EtaConfig>, onAnswer: (Map<Int, String>?) -> Unit,
) {
    val questionnaire = approval.question ?: return
    val colors = etaUi
    val header = stringResource(when {
        approval.codexInput == null -> R.string.eta_chat_qwen_question
        approval.blocking -> R.string.eta_codex_question_required
        else -> R.string.eta_codex_question_optional
    })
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
            EtaText(questionnaire.questions[form.index].text, size = 14, maxLines = 2)
        }
        EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(12.dp))
    }
    if (open) EtaQuestionSheet(header, approval.codexInput, questionnaire, form.index, form.drafts, credentials, onIndex = { form.index = it }, onAnswer = { answer ->
        onAnswer(answer)
        if (answer == null) open = false
    }, onClose = { open = false })
}

@Composable
private fun EtaQuestionSheet(
    header: String, input: EtaCodexInput?,
    questionnaire: EtaQuestionnaire, index: Int, drafts: MutableMap<Int, EtaQuestionDraft>, credentials: List<EtaConfig>, onIndex: (Int) -> Unit,
    onAnswer: (Map<Int, String>?) -> Unit, onClose: () -> Unit,
) {
    val colors = etaUi
    val question = questionnaire.questions[index]
    val draft = drafts[index] ?: EtaQuestionDraft()
    val issue = draft.issue(question, credentials)
    val last = index == questionnaire.questions.lastIndex
    EtaMobileSheet(header, onClose = onClose, secure = true, onBack = if (index > 0) ({ onIndex(index - 1) }) else null) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            state = remember(index) { LazyListState() },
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
                        drafts[index] = draft.toggle(question, i)
                    }
                    if (option.description.isNotBlank()) EtaText(option.description, Modifier.padding(horizontal = 6.dp),
                        color = colors.secondary, size = 12, maxLines = 2)
                }
            }
            if (input?.allowsText(index) != false) item {
                if (draft.writing || question.options.isEmpty()) {
                    EtaField(draft.text, { drafts[index] = draft.copy(text = it) },
                        stringResource(R.string.eta_chat_question_own), multiline = true)
                } else EtaPill(stringResource(R.string.eta_chat_question_own), onClick = { drafts[index] = draft.write(question) })
            }
        }
        val problem = when (issue) {
            EtaQuestionIssue.TooLong -> stringResource(R.string.eta_chat_input_limit, ETA_QUESTION_ANSWER_LIMIT)
            EtaQuestionIssue.ContainsKey -> stringResource(R.string.eta_chat_key_in_message)
            else -> null
        }
        if (problem != null) EtaText(problem, Modifier.padding(horizontal = 14.dp), size = 13, color = colors.danger)
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            EtaPill(stringResource(R.string.eta_chat_question_skip), modifier = Modifier.weight(1f)) { onAnswer(null) }
            EtaPill(stringResource(if (last) R.string.voice_send else R.string.eta_chat_question_next),
                enabled = issue == null, primary = true, modifier = Modifier.weight(1f)) {
                if (last) {
                    val answers = questionnaire.questions.indices.associateWith { key ->
                        drafts[key]?.answer(questionnaire.questions[key]).orEmpty()
                    }
                    if (questionnaire.answers(answers) != null) onAnswer(answers)
                } else onIndex(index + 1)
            }
        }
    }
}
