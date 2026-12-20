package dev.omalauncher.eta

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@StringRes
internal fun etaQueueTitle(sending: Boolean, needsReview: Boolean, offline: Boolean): Int = when {
    sending -> R.string.eta_queue_sending
    needsReview -> R.string.eta_queue_review
    offline -> R.string.eta_queue_waiting_network
    else -> R.string.eta_queue_pending
}

@Composable
internal fun EtaFollowUpActions(
    model: EtaChatModel, @StringRes title: Int, clarify: Boolean, onReview: () -> Unit,
) {
    val count = model.queuedMessages.size
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (count > 0) {
            val label = if (title == R.string.eta_queue_pending) R.string.eta_tasks_queued else title
            EtaPill(stringResource(label) + " · $count", icon = EtaIcon.Clock,
                modifier = Modifier.testTag("eta_followup_open"), onClick = onReview)
        }
        if (model.canQueueMessage) {
            EtaPill(stringResource(if (model.running) R.string.eta_followup_after else R.string.eta_queue_add),
                icon = EtaIcon.Plus, modifier = Modifier.testTag("eta_followup_append"), onClick = model::queueMessage)
            if (clarify && model.draft.isNotBlank() && model.attachments.isEmpty()) {
                EtaPill(stringResource(R.string.eta_followup_now), enabled = model.canSteer,
                    modifier = Modifier.testTag("eta_followup_now"), onClick = model::steer)
            }
        }
    }
}

@Composable
internal fun EtaFollowUpSheet(model: EtaChatModel, onClose: () -> Unit) {
    val messages = model.queuedMessages
    val title = etaQueueTitle(model.queuedSending, model.queuedNeedsReview, model.queuedWaitingForNetwork)
    DisposableEffect(model) {
        onDispose { model.editingQueuedId = null }
    }
    val heading = if (messages.size > 1 && title == R.string.eta_queue_pending) R.string.eta_tasks_queued else title
    EtaMobileSheet(stringResource(heading) + " · " + messages.size, onClose, secure = true) {
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            messages.forEachIndexed { index, item ->
                key(item.id) { EtaFollowUpRow(model, item, index, messages.size) }
            }
        }
    }
}

@Composable
private fun EtaFollowUpRow(model: EtaChatModel, item: EtaQueuedMessage, index: Int, count: Int) {
    val editing = model.editingQueuedId == item.id
    val unlocked = model.editingQueuedId == null
    Column(Modifier.fillMaxWidth().testTag("eta_followup_$index"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (count > 1) EtaText("${index + 1} / $count", size = 12, color = etaUi.secondary)
        item.quote?.let { EtaQuoteExcerpt(it, Modifier.fillMaxWidth()) }
        if (!editing && item.text.isNotBlank()) EtaText(item.text, size = 14)
        for (file in item.attachments) EtaText(file.name, size = 13, color = etaUi.secondary)
        if (index == 0 && !model.queuedSending) {
            if (model.queuedNeedsReview) EtaText(stringResource(R.string.eta_queue_review_help), size = 13, color = etaUi.secondary)
            else if (item.delivery == EtaQueueDelivery.OnReconnect) {
                EtaText(stringResource(R.string.eta_queue_reconnect_help), size = 13, color = etaUi.secondary)
            }
        }
        if (editing) {
            var text by remember { mutableStateOf(item.text) }
            EtaField(text, { if (it.etaPromptFits()) text = it }, stringResource(R.string.eta_surface_ask),
                enabled = model.canRewriteFollowUp(item), multiline = true)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EtaPill(stringResource(R.string.eta_chat_save), enabled = model.canRewriteFollowUp(item) &&
                    (text.isNotBlank() || item.attachments.isNotEmpty()), primary = true) { model.rewriteFollowUp(item, text) }
                EtaPill(stringResource(R.string.files_cancel)) { model.editingQueuedId = null }
            }
        } else {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (index == 0 && !model.running) {
                    EtaIconButton(EtaIcon.Send, stringResource(R.string.voice_send), model.canSendQueuedMessage, primary = true) {
                        model.sendQueuedMessage(item)
                    }
                }
                EtaIconButton(EtaIcon.NewChat, stringResource(R.string.files_edit), unlocked && model.canRewriteFollowUp(item)) {
                    model.editingQueuedId = item.id
                }
                if (count > 1) {
                    Box(Modifier.rotate(180f)) {
                        EtaIconButton(EtaIcon.Chevron, stringResource(R.string.eta_control_up), unlocked && model.canMoveFollowUp(item, -1)) {
                            model.moveFollowUp(item, -1)
                        }
                    }
                    EtaIconButton(EtaIcon.Chevron, stringResource(R.string.eta_control_down), unlocked && model.canMoveFollowUp(item, 1)) {
                        model.moveFollowUp(item, 1)
                    }
                }
                EtaIconButton(EtaIcon.Trash, stringResource(R.string.eta_queue_remove), unlocked && model.canRemoveQueuedMessage) {
                    model.removeFollowUp(item)
                }
                EtaPill(stringResource(R.string.eta_queue_edit), enabled = unlocked && model.canEditQueuedMessage) {
                    model.restoreFollowUp(item)
                }
            }
        }
    }
}
