package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

internal fun EtaChatModel.canRequestPeerReview() =
    consoleAgent == null && config != null && !profileMissing && canChooseOptions && !hasInterruptedRun &&
        queuedMessage == null && editingQueuedId == null && draft.isNotBlank() && !checkingAccess &&
        accessSelection.allowsSending && !willReuseReference

@Composable
internal fun EtaPeerSheet(model: EtaChatModel, close: () -> Unit) {
    val recipient = remember(model) { model.config?.conversationKey }
    val config = model.config
    EtaMobileSheet(stringResource(R.string.eta_peers), close, secure = true) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (config != null) EtaText(config.modelLabel, size = 15, strong = true)
            EtaText(stringResource(R.string.eta_peers_detail, config?.modelLabel.orEmpty()), size = 14, color = etaUi.secondary)
            if (model.draft.isNotBlank()) EtaText(model.draft, size = 15, maxLines = 5)
            val ready = model.canRequestPeerReview() && recipient == config?.conversationKey
            if (!ready) EtaText(stringResource(R.string.eta_peers_prompt), size = 13, color = etaUi.secondary)
            EtaPill(stringResource(R.string.voice_send), enabled = ready, primary = true,
                modifier = Modifier.fillMaxWidth().testTag("eta_review_send")) {
                if (recipient == model.config?.conversationKey && model.canRequestPeerReview()) {
                    close()
                    model.sendWithReview()
                }
            }
        }
    }
}

@Composable
internal fun EtaPeerStatus(model: EtaChatModel) {
    val status = model.apiControl?.reviewProgress ?: return
    val issue = if (status.failures > 0) " · " + stringResource(R.string.eta_peers_failed, status.failures) else ""
    EtaText(stringResource(R.string.eta_peers) + " · ${status.done}/2" + issue,
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("eta_review_progress"), size = 13, color = etaUi.secondary)
}
