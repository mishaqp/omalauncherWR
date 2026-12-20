package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun EtaRecallSheet(model: EtaChatModel, request: EtaRecallRequest?, close: () -> Unit) {
    val owner = etaPersonalOwner(model)
    val profile = model.config?.conversationKey
    val recipient = model.config?.modelLabel.orEmpty()
    val scope = rememberCoroutineScope()
    key(request, model, owner, profile) {
        var query by remember { mutableStateOf(request?.query.orEmpty()) }
        var selected by remember { mutableStateOf<EtaPriorExcerpt?>(null) }
        var busy by remember { mutableStateOf(false) }
        var stale by remember { mutableStateOf(false) }
        var results by remember(query) { mutableStateOf<List<EtaPriorExcerpt>?>(null) }
        fun cancel() {
            request?.result?.complete(null)
            close()
        }
        fun active() = !model.profileMissing && owner == etaPersonalOwner(model) && model.config?.conversationKey == profile &&
            model.recall.request === request && (request?.let { it.owner == owner && it.result.isActive }
                ?: (model.canChooseOptions && model.quote == null))
        LaunchedEffect(query) {
            if (!active()) {
                cancel()
                return@LaunchedEffect
            }
            if (query.isBlank()) return@LaunchedEffect
            delay(300)
            val hits = model.recall.find(owner, query, model.conversations, model.sessionId)
            if (active()) results = hits.filter { hit ->
                model.credentials.none { it.hasSecretIn(hit.quote.excerpt) || it.hasSecretIn(hit.title) }
            }
        }
        val confirm = selected
        EtaMobileSheet(stringResource(R.string.eta_recall), ::cancel, secure = true) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val share = if (request == null) stringResource(R.string.eta_quote_reply) else stringResource(R.string.eta_recall_share, recipient)
                EtaText(if (request == null) stringResource(R.string.eta_recall_info) else share, size = 14, color = etaUi.secondary)
                if (confirm == null) {
                    EtaField(query, { query = it.etaTextPrefix(ETA_HISTORY_QUERY_LIMIT); stale = false },
                        stringResource(R.string.eta_chat_search_history), Modifier.testTag("eta_recall_query"))
                    if (stale) EtaText(stringResource(R.string.eta_chat_search_saved_unavailable))
                    else if (query.isNotBlank() && results.isNullOrEmpty()) {
                        EtaText(stringResource(if (results == null) R.string.eta_chat_searching_history else R.string.eta_recall_empty))
                    }
                    results.orEmpty().forEachIndexed { index, hit ->
                        EtaActionRow(hit.title, EtaIcon.Clock, hit.quote.excerpt, modifier = Modifier.testTag("eta_recall_hit_$index")) {
                            selected = hit
                        }
                    }
                } else {
                    EtaText(confirm.title, size = 14, color = etaUi.secondary)
                    EtaText(confirm.quote.excerpt)
                    EtaActionRow(share, if (request == null) EtaIcon.Check else EtaIcon.Send, enabled = !busy && active(), prominent = true,
                        modifier = Modifier.testTag("eta_recall_accept")) {
                        busy = true
                        scope.launch {
                            if (model.recall.current(confirm, owner, query) && active() &&
                                model.credentials.none { it.hasSecretIn(confirm.quote.excerpt) }) {
                                if (request == null) model.chooseQuote(confirm.quote) else request.result.complete(confirm.quote)
                                close()
                            } else {
                                stale = true
                                selected = null
                            }
                            busy = false
                        }
                    }
                    EtaActionRow(stringResource(R.string.eta_chat_search_back), EtaIcon.Retry, enabled = !busy) { selected = null }
                }
                EtaActionRow(stringResource(R.string.files_cancel), EtaIcon.Close) { cancel() }
            }
        }
    }
}
