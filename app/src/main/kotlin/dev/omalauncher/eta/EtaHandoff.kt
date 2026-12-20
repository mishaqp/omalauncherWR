package dev.omalauncher.eta

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

internal data class EtaHandoffBinding(
    val console: EtaConsoleAgent?, val account: String?, val target: String?, val workspace: String?,
    val focus: String? = target,
)

internal fun EtaChatModel.handoffBinding() =
    EtaHandoffBinding(consoleAgent, config?.conversationKey, historyTarget, workspace, focusTarget)

internal data class EtaHandoffOrigin(val id: String, val from: EtaHandoffBinding, val to: EtaHandoffBinding) {
    fun matches(source: String?, original: EtaHandoffBinding, destination: EtaHandoffBinding) =
        source == id && from == original && to == destination && from.target == to.target
}

internal fun etaHandoffRecipient(config: EtaConfig, profiles: List<EtaConfig>): String {
    val label = etaComposerModelName(config, profiles)
    return if (config.provider == EtaProviderId.CUSTOM) label + config.modelLabel.removePrefix(config.model) else label
}

private fun etaHandoffExcerpt(text: String, credentials: List<EtaConfig>): String {
    val visible = text.filterNot { it.category == CharCategory.FORMAT || it.isISOControl() && it != '\n' && it != '\t' }
    return credentials.fold(visible) { result, config -> config.redact(result) }
}

internal fun etaVisibleHandoff(
    history: List<EtaMessage>, labels: EtaBriefLabels, credentials: List<EtaConfig>, streamed: String = "",
): String {
    val first = history.firstOrNull {
        it.role == "user" && !it.recoveryContinuation && !it.liveClarification && !it.planRevision && it.text.isNotBlank()
    }
    val recent = history.asReversed().asSequence().filter {
        !it.recoveryContinuation && !it.planRevision && !it.liveClarification && it !== first && it.text.isNotBlank() &&
            (it.role == "user" || it.role == "assistant")
    }.take(6).toList().asReversed()
    val visible = (listOfNotNull(first) + recent).map { EtaMessage(it.role, etaHandoffExcerpt(it.text, credentials)) }
    return etaPrepareChatBrief(visible, labels, etaHandoffExcerpt(streamed, credentials))
}

internal fun etaHandoffAnswer(history: List<EtaMessage>, credentials: List<EtaConfig>): String? {
    val answer = history.lastOrNull { it.role == "assistant" || it.role == "user" }
        ?.takeIf { it.role == "assistant" } ?: return null
    return etaBriefExcerpt(etaHandoffExcerpt(answer.text, credentials), 1800).takeIf(String::isNotBlank)
}

private fun EtaChatModel.canReceiveHandoff() = canChooseOptions && configured && !hasInterruptedRun &&
    draft.isEmpty() && attachments.isEmpty() && quote == null && queuedMessage == null &&
    !steerPending && referenceImages.isEmpty()

@Composable
internal fun EtaHandoffReturn(model: EtaChatModel, onSelect: (String) -> Unit) {
    if (model.loading) return
    val source = EtaChatSessions.handoffSource(model) ?: return
    val answer = remember(model, model.messages, model.running, model.credentials) {
        if (model.running) null else etaHandoffAnswer(model.messages, model.credentials)
    }
    var preview by remember(model, source, answer) { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EtaPill(stringResource(R.string.eta_handoff_original), modifier = Modifier.testTag("eta_handoff_original")) {
            if (source === EtaChatSessions.handoffSource(model)) onSelect(source.sessionId)
        }
        if (answer != null) EtaPill(stringResource(R.string.eta_handoff_return), modifier = Modifier.testTag("eta_handoff_review_reply")) {
            preview = answer
        }
    }
    val text = preview ?: return
    EtaMobileSheet(stringResource(R.string.eta_handoff_return), onClose = { preview = null }, secure = true) {
        val allowed = source.canReceiveHandoff()
        val invalid = model.credentials.any { it.hasSecretIn(text) }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaText(source.config?.let { etaHandoffRecipient(it, source.profiles) } ?: etaCurrentModel(source), strong = true)
            EtaText(stringResource(if (allowed) R.string.eta_handoff_review_return else R.string.eta_handoff_busy),
                size = 13, color = etaUi.secondary)
            EtaField(text, { if (it.etaPromptFits()) preview = it }, stringResource(R.string.eta_handoff_capsule),
                modifier = Modifier.heightIn(min = 100.dp), multiline = true)
            if (invalid) EtaText(stringResource(R.string.eta_chat_key_in_message), size = 13, color = etaUi.danger)
        }
        EtaPill(stringResource(R.string.eta_handoff_open_draft), allowed && !invalid && etaContextBriefValid(text), primary = true,
            modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("eta_handoff_apply_reply")) {
            if (!model.running && answer == etaHandoffAnswer(model.messages, model.credentials) &&
                source === EtaChatSessions.handoffSource(model) && source.canReceiveHandoff() &&
                model.credentials.none { it.hasSecretIn(text) } && etaContextBriefValid(text)) {
                source.updateDraft(text)
                preview = null
                onSelect(source.sessionId)
            }
        }
    }
}
