package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun EtaWorkshopModelPicker(
    chat: EtaChatModel, runner: EtaWorkshopRunner, current: EtaWorkshopModel?,
    onCodexLogin: () -> Unit, onClose: () -> Unit, onPick: (EtaWorkshopModel) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val colors = etaUi
    var agent by remember { mutableStateOf<EtaConsoleAgent?>(null) }
    var catalogue by remember { mutableStateOf<EtaConsoleCatalogue?>(null) }
    var candidate by remember { mutableStateOf<EtaWorkshopModel?>(null) }
    var options by remember { mutableStateOf<List<EtaConsoleChoice>>(emptyList()) }
    var configuring by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun back() {
        when {
            candidate != null -> candidate = null
            agent != null -> { agent = null; catalogue = null }
            else -> { onClose(); return }
        }
        failed = false
    }
    if (configuring) {
        EtaProviderDialog(chat, onDismiss = { if (!chat.saving) configuring = false }, onSaved = { configuring = false },
            onCodexLogin = { configuring = false; onCodexLogin() })
        return
    }
    val selection = candidate
    val cli = agent
    val offer = catalogue
    EtaMobileSheet(stringResource(if (selection != null) R.string.eta_reasoning_title else R.string.eta_chat_select_model),
        onClose = onClose, onBack = if (selection != null || cli != null) ({ if (!loading) back() }) else null) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 530.dp), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (selection != null) {
                val picked = selection.effortKey()
                item { EtaText(selection.label, size = 14, color = colors.secondary) }
                if (!loading) {
                    item {
                        EtaActionRow(stringResource(R.string.eta_reasoning_auto), EtaIcon.Check, prominent = picked == null) {
                            onPick(selection.withEffort(null))
                        }
                    }
                    for (level in options) item {
                        EtaActionRow(etaWorkshopReasoningLabel(level.id, level.name), EtaIcon.Check, prominent = level.id == picked) {
                            onPick(selection.withEffort(level.id))
                        }
                    }
                    if (options.isEmpty() && !failed) item {
                        EtaText(stringResource(R.string.eta_reasoning_unsupported), size = 13, color = colors.secondary)
                    }
                }
            } else if (cli != null) {
                if (offer != null) {
                    val models = offer.models.filter { offer.allowModelSelection || it.id == offer.current.model }
                    if (models.isEmpty()) item {
                        EtaActionRow(cli.label, EtaIcon.Terminal, detail = offer.current.model) {
                            candidate = EtaWorkshopModel.Console(cli, offer.current.copy(reasoning = null), offer.current.model ?: cli.label, offer.imageInput)
                            options = emptyList()
                        }
                    }
                    for (row in models) item {
                        EtaActionRow(row.name, EtaIcon.Terminal, detail = cli.label) {
                            val saved = current as? EtaWorkshopModel.Console
                            val settings = if (saved?.agent == cli && saved.settings.model == row.id) saved.settings
                                else EtaConsoleSettings(model = row.id)
                            candidate = EtaWorkshopModel.Console(cli, settings, row.name, row.imageInput ?: offer.imageInput)
                            options = row.reasoning
                        }
                    }
                }
            } else {
                for (profile in chat.profiles) item {
                    val saved = (current as? EtaWorkshopModel.Api)?.takeIf { it.key == profile.conversationKey }
                    val label = if (profile.provider == EtaProviderId.CUSTOM) profile.modelLabel
                        else etaComposerModelName(profile, chat.profiles)
                    EtaActionRow(label, EtaIcon.Chat, detail = profile.provider.label, prominent = saved != null,
                        enabled = !loading) {
                        candidate = saved?.copy(label = label) ?: EtaWorkshopModel.Api(profile.conversationKey, label, profile.effectiveReasoning)
                        options = emptyList()
                        failed = false
                        loading = true
                        scope.launch {
                            try {
                                options = runner.reasoning(profile).map { EtaConsoleChoice(it.wire, it.wire) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                loading = false
                            }
                        }
                    }
                }
                item {
                    EtaActionRow(stringResource(R.string.eta_chat_open_settings), EtaIcon.Settings,
                        enabled = chat.canChooseOptions && !loading) { configuring = true }
                }
                for (local in EtaConsoleAgent.entries.filter { it.supportsNoTools }) item {
                    EtaActionRow(stringResource(local.title), EtaIcon.Terminal, enabled = chat.archAvailable && !loading) {
                        agent = local
                        failed = false
                        loading = true
                        scope.launch {
                            try {
                                catalogue = runner.models(local)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                loading = false
                            }
                        }
                    }
                }
            }
            if (loading) item { EtaText(stringResource(R.string.eta_reasoning_loading), size = 13, color = colors.secondary) }
            if (failed) item { EtaText(stringResource(R.string.eta_reasoning_refresh_error), size = 13, color = colors.danger) }
        }
    }
}

private fun EtaWorkshopModel.effortKey(): String? = when (this) {
    is EtaWorkshopModel.Api -> effort?.wire
    is EtaWorkshopModel.Console -> settings.reasoning
}

private fun EtaWorkshopModel.withEffort(id: String?): EtaWorkshopModel = when (this) {
    is EtaWorkshopModel.Api -> copy(effort = EtaReasoningEffort.fromWire(id))
    is EtaWorkshopModel.Console -> copy(settings = settings.copy(reasoning = id))
}

@Composable
internal fun etaWorkshopReasoningLabel(id: String, name: String): String = when {
    id == "ultra" -> stringResource(R.string.eta_console_reasoning_ultra)
    else -> EtaReasoningEffort.fromWire(id)?.let { stringResource(it.label()) } ?: name
}
