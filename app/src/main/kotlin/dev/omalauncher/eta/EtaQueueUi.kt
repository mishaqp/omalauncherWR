package dev.omalauncher.eta

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
internal fun EtaQueuedMessageSheet(
    queued: EtaQueuedMessage, @StringRes title: Int, canEdit: Boolean, canSend: Boolean, canRemove: Boolean,
    onClose: () -> Unit, onEdit: () -> Unit, onSend: () -> Unit, onRemove: () -> Unit,
) {
    EtaMobileSheet(stringResource(title), onClose, secure = true) {
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            queued.quote?.let { EtaQuoteExcerpt(it, Modifier.fillMaxWidth()) }
            if (queued.text.isNotBlank()) EtaText(queued.text, size = 14)
            for (file in queued.attachments) EtaText(file.name, size = 13, color = etaUi.secondary)
            if (title == R.string.eta_queue_review) EtaText(stringResource(R.string.eta_queue_review_help), size = 13, color = etaUi.secondary)
            else if (title != R.string.eta_queue_sending && queued.delivery == EtaQueueDelivery.OnReconnect) {
                EtaText(stringResource(R.string.eta_queue_reconnect_help), size = 13, color = etaUi.secondary)
            }
            EtaActionRow(stringResource(R.string.eta_queue_edit), EtaIcon.Chat, enabled = canEdit, onClick = onEdit)
            EtaActionRow(stringResource(R.string.voice_send), EtaIcon.Send, enabled = canSend, onClick = onSend)
            EtaActionRow(stringResource(R.string.eta_queue_remove), EtaIcon.Trash, enabled = canRemove, onClick = onRemove)
        }
    }
}
