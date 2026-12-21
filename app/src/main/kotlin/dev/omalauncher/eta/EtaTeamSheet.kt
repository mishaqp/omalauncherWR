package dev.omalauncher.eta

import android.text.format.DateUtils
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun EtaChatModel.canRequestTeam() =
    configured && !profileMissing && canChooseOptions && !hasInterruptedRun && queuedMessage == null &&
        editingQueuedId == null && draft.isNotBlank() && !checkingAccess && accessSelection.allowsSending && !willReuseReference

private fun EtaConfig.teamTarget() = EtaWorkshopModel.Api(conversationKey, "${provider.label} · $modelLabel")

private fun EtaConsoleAgent.teamTarget(settings: EtaConsoleSettings, defaultLabel: String) =
    EtaWorkshopModel.Console(this, settings, "$label · ${settings.model ?: defaultLabel}")

private fun EtaChatModel.leader(defaultLabel: String): EtaWorkshopModel? =
    consoleAgent?.teamTarget(consoleSettings, defaultLabel) ?: config?.teamTarget()

@Composable
internal fun EtaTeamSheet(model: EtaChatModel, close: () -> Unit) {
    val defaultLabel = stringResource(R.string.eta_console_cli_defaults)
    val lead = remember(model) { model.leader(defaultLabel) }
    val owner = remember(model) { etaPersonalOwner(model) }
    if (owner != etaPersonalOwner(model)) {
        LaunchedEffect(model) { close() }
        return
    }
    val draft = remember(model) { model.draft }
    val quote = remember(model) { model.quote }
    val files = remember(model) { model.nextRequestFiles }
    val texts = etaTeamTexts(files.items)
    var share by remember(model) { mutableStateOf(false) }
    val defaults = remember(model) {
        val first = lead?.takeUnless { it is EtaWorkshopModel.Console && !it.agent.supportsNoTools }
        EtaRoleRoutes(first?.let { target -> EtaTeamRole.entries.associateWith { target } }.orEmpty())
    }
    val scope = rememberCoroutineScope()
    var routes by remember(model) { mutableStateOf(defaults) }
    var saved by remember(model) { mutableStateOf<EtaRoleRoutes?>(null) }
    var busy by remember(model) { mutableStateOf(true) }
    var failed by remember(model) { mutableStateOf(false) }
    var pricing by remember(model) { mutableStateOf(false) }
    LaunchedEffect(model, owner) {
        try {
            saved = withContext(Dispatchers.IO) { etaRoutes(model).team(owner) }
            routes = saved ?: defaults
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        } finally {
            busy = false
        }
    }
    fun store(next: EtaRoleRoutes?) {
        if (busy || owner != etaPersonalOwner(model)) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { etaRoutes(model).saveTeam(owner, next) }
                saved = next
                routes = next ?: defaults
                failed = false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    val assigned = routes.assign(model.profiles, model.archAvailable)
    val selected = routes.choices
    val models = selected.values.filter { it.hasFixedModel }.distinctBy { it.rateKey }
    val valid = models.all { target -> routes.rates[target.rateKey].let { it.isNullOrBlank() || etaPrice(it) != null } }
    var choosing by remember(model) { mutableStateOf<EtaTeamRole?>(null) }
    val role = choosing
    if (role != null) {
        EtaTeamPicker(model, role, selected[role], close, back = { choosing = null }) { target ->
            val next = if (selected.isEmpty()) EtaTeamRole.entries.associateWith { target } else selected + (role to target)
            routes = routes.copy(choices = next, rates = routes.rates.filterKeys { key -> next.values.any { it.rateKey == key } })
            choosing = null
        }
        return
    }
    fun current(): EtaTeamPlan? {
        if (busy || !valid || assigned.size != EtaTeamRole.entries.size || owner != etaPersonalOwner(model) ||
            assigned != routes.assign(model.profiles, model.archAvailable) || lead == null || lead != model.leader(defaultLabel) || draft != model.draft ||
            quote != model.quote || files != model.nextRequestFiles || !model.canRequestTeam()) return null
        return EtaTeamPlan(assigned, share).takeIf { it.available(model.profiles, model.archAvailable) }
    }
    EtaMobileSheet(stringResource(R.string.eta_team), close, secure = true) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            EtaText(stringResource(R.string.eta_team_detail, lead?.label.orEmpty()), size = 14, color = etaUi.secondary)
            if (quote != null) EtaText("«${quote.excerpt}»", size = 14, color = etaUi.secondary)
            if (draft.isNotBlank()) EtaText(draft, size = 15)
            if (texts.isNotEmpty()) {
                EtaPill(stringResource(R.string.eta_team_share), selected = share, icon = if (share) EtaIcon.Check else EtaIcon.File,
                    modifier = Modifier.fillMaxWidth().testTag("eta_team_share")) { share = !share }
                for (file in texts) EtaText(file.name, size = 13, color = etaUi.secondary)
            }
            for (entry in EtaTeamRole.entries) {
                val target = assigned[entry]
                val detail = when {
                    target == null && selected[entry] != null -> stringResource(R.string.eta_chat_profile_missing)
                    target == null -> stringResource(R.string.eta_chat_select_model)
                    target != selected[entry] -> selected.getValue(entry).label + " → " + target.label
                    else -> target.label
                }
                EtaActionRow(stringResource(entry.label), if (target is EtaWorkshopModel.Console) EtaIcon.Terminal else EtaIcon.Models,
                    detail = detail,
                    enabled = !busy && (selected.isNotEmpty() || entry == EtaTeamRole.Planning),
                    detailMaxLines = Int.MAX_VALUE,
                    modifier = Modifier.testTag("eta_team_${entry.name}")) { choosing = entry }
            }
            if (models.size > 1 || routes.economy) {
                EtaActionRow(stringResource(R.string.eta_route_rates), EtaIcon.Settings,
                    detail = if (routes.economy) stringResource(R.string.eta_route_budget) else null,
                    enabled = !busy, modifier = Modifier.testTag("eta_team_rates")) { pricing = !pricing }
                if (pricing) {
                    EtaText(stringResource(R.string.eta_route_hint), size = 13, color = etaUi.secondary)
                    for ((index, target) in models.withIndex()) {
                        val key = target.rateKey
                        val rate = routes.rates[key].orEmpty()
                        val price = stringResource(R.string.eta_route_price)
                        EtaText(target.label, size = 13)
                        EtaField(rate, { value ->
                            routes = routes.copy(rates = routes.rates + (key to value.trim().take(19)))
                        }, price, Modifier.fillMaxWidth().testTag("eta_team_price_$index"), enabled = !busy, small = true)
                        if (rate.isNotBlank() && etaPrice(rate) == null) EtaText(price, size = 13, color = etaUi.danger)
                    }
                    EtaPill(stringResource(R.string.eta_route_budget), enabled = !busy && valid && (routes.economy ||
                        models.count { etaPrice(routes.rates[it.rateKey].orEmpty()) != null } > 1),
                        selected = routes.economy, icon = EtaIcon.Check, modifier = Modifier.fillMaxWidth().testTag("eta_team_budget")) {
                        routes = routes.copy(economy = !routes.economy)
                    }
                }
            }
            if (failed) EtaText(stringResource(R.string.eta_chat_storage_error), size = 13, color = etaUi.danger)
            if (saved != routes && selected.isNotEmpty()) {
                EtaPill(stringResource(R.string.eta_route_save), enabled = !busy && valid && assigned.size == EtaTeamRole.entries.size,
                    modifier = Modifier.fillMaxWidth().testTag("eta_team_save")) { store(routes) }
            }
            if (saved != null || failed) EtaPill(stringResource(R.string.eta_route_forget), enabled = !busy,
                modifier = Modifier.fillMaxWidth().testTag("eta_team_forget")) { store(null) }
            if (!busy && current() == null) EtaText(stringResource(R.string.eta_team_start), size = 13, color = etaUi.secondary)
        }
        EtaPill(stringResource(R.string.voice_send), enabled = current() != null, primary = true,
            modifier = Modifier.padding(14.dp).fillMaxWidth().testTag("eta_team_send")) {
            current()?.let { plan ->
                close()
                model.sendWithTeam(plan)
            }
        }
    }
}

@Composable
private fun EtaTeamPicker(
    chat: EtaChatModel, role: EtaTeamRole, current: EtaWorkshopModel?, close: () -> Unit,
    back: () -> Unit, pick: (EtaWorkshopModel) -> Unit,
) {
    var cli by remember { mutableStateOf<EtaConsoleAgent?>(null) }
    val agent = cli
    var catalogue by remember(agent) { mutableStateOf<EtaConsoleCatalogue?>(null) }
    var failed by remember(agent) { mutableStateOf(false) }
    val defaultLabel = stringResource(R.string.eta_console_cli_defaults)
    LaunchedEffect(agent) {
        if (agent != null) {
            try {
                catalogue = EtaLocalCodexRuntime(chat.runtime).options(null, agent, workshopOnly = true)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    EtaMobileSheet(stringResource(role.label), close, onBack = { if (agent == null) back() else cli = null }, secure = true) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 530.dp), contentPadding = PaddingValues(14.dp)) {
            if (agent == null) {
                for (profile in chat.profiles) item {
                    val target = profile.teamTarget()
                    EtaActionRow(profile.modelLabel, EtaIcon.Chat, detail = profile.provider.label, prominent = current == target) {
                        pick(target)
                    }
                }
                for (local in EtaConsoleAgent.entries.filter { it.supportsNoTools }) item {
                    EtaActionRow(stringResource(local.title), EtaIcon.Terminal, enabled = chat.archAvailable) { cli = local }
                }
            } else {
                val offer = catalogue
                if (offer == null) item {
                    EtaText(stringResource(if (failed) R.string.eta_console_options_unavailable else R.string.eta_api_loading_models))
                } else {
                    val choices = offer.models.filter { offer.allowModelSelection || it.id == offer.current.model }
                    if (choices.isEmpty()) item {
                        EtaActionRow(defaultLabel, EtaIcon.Terminal, detail = agent.label) {
                            pick(agent.teamTarget(offer.current, defaultLabel))
                        }
                    }
                    for (choice in choices) item {
                        val target = agent.teamTarget(EtaConsoleSettings(model = choice.id), defaultLabel)
                        EtaActionRow(choice.name, EtaIcon.Terminal, detail = agent.label, prominent = current == target) { pick(target) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EtaTeamSummary(progress: EtaTeamProgress) {
    val failed = if (progress.failures > 0) " · " + stringResource(R.string.eta_peers_failed, progress.failures) else ""
    EtaText(stringResource(R.string.eta_team) + " · ${progress.done}/${progress.members.size}" + failed,
        size = 13, strong = true, color = etaUi.secondary)
}

@Composable
internal fun EtaTeamStatus(model: EtaChatModel, expandedByDefault: Boolean = false) {
    val progress = model.teamProgress ?: return
    if (progress.owner != etaPersonalOwner(model)) return
    var expanded by remember(model) { mutableStateOf(expandedByDefault) }
    var selected by remember(model) { mutableStateOf<EtaTeamRole?>(null) }
    val running = progress.members.any { it.state == EtaTeamState.Running }
    var now by remember(model) { mutableLongStateOf(System.nanoTime()) }
    LaunchedEffect(running, expanded, selected) {
        while (running && (expanded || selected != null)) {
            now = System.nanoTime()
            delay(1_000L)
        }
    }
    val colors = etaUi
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latest = model.apiControl?.phase?.label()?.takeIf { progress.done < progress.members.size }
        ?: progress.members.firstOrNull { it.state == EtaTeamState.Running }?.role?.label
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("eta_team_progress").animateContentSize(tween(160))) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
            if (expanded) collapse { expanded = false; true } else expand { expanded = true; true }
        }.clickable(role = Role.Button) { expanded = !expanded },
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EtaTeamSummary(progress)
                if (latest != null) EtaText(stringResource(latest), size = 13)
            }
            val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(160), label = "team")
            EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.padding(4.dp).size(16.dp).rotate(angle))
        }
        if (expanded) {
            val limit = if (expandedByDefault) Modifier else Modifier.heightIn(max = 208.dp).verticalScroll(rememberScrollState())
            Column(Modifier.fillMaxWidth().then(limit)) {
                for ((index, member) in progress.members.withIndex()) {
                    Row(Modifier.fillMaxWidth().drawBehind {
                        val inset = 6.dp.toPx()
                        val x = if (rtl) size.width - inset else inset
                        val y = size.height / 2
                        drawLine(colors.outline, Offset(x, 0f), Offset(x, if (index == progress.members.lastIndex) y else size.height), 1.dp.toPx())
                        drawLine(colors.outline, Offset(x, y), Offset(x + if (rtl) -2 * inset else 2 * inset, y), 1.dp.toPx())
                    }.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        val title = stringResource(member.role.label)
                        val state = stringResource(member.state.label)
                        val count = member.tokens?.let { stringResource(R.string.eta_task_tokens, it) }
                        val elapsed = member.elapsedMillis(now)?.let { DateUtils.formatElapsedTime(it / 1000) }
                        val icon = when (member.state) {
                            EtaTeamState.Done -> EtaIcon.Check
                            EtaTeamState.Failed -> EtaIcon.Info
                            EtaTeamState.Cancelled -> EtaIcon.Stop
                            else -> EtaIcon.Clock
                        }
                        EtaActionRow("$title · $state", icon, prominent = member.state == EtaTeamState.Running,
                            detail = listOfNotNull(elapsed, count, member.label).joinToString("   "), detailMaxLines = 3,
                            modifier = Modifier.weight(1f).testTag("eta_team_member_${member.role.name}")) {
                            selected = member.role
                        }
                        member.cancel?.let { stop -> EtaIconButton(EtaIcon.Stop, stringResource(R.string.eta_run_stop) + " · $title", onClick = stop) }
                    }
                }
            }
        }
    }
    val member = progress.members.firstOrNull { it.role == selected } ?: return
    EtaMobileSheet(stringResource(member.role.label), { selected = null }, secure = true) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaText(member.label + " · " + stringResource(member.state.label), size = 14, strong = true)
            member.issue?.let { EtaText(stringResource(it.label), size = 14, color = colors.danger) }
            member.elapsedMillis(now)?.let { EtaText(stringResource(R.string.eta_run_elapsed, DateUtils.formatElapsedTime(it / 1000)), size = 13) }
            member.tokens?.let { tokens ->
                val usage = if (member.usage.reports == 1) stringResource(R.string.eta_task_tokens, tokens)
                    else stringResource(R.string.eta_control_tokens, tokens, member.usage.reports)
                EtaText(usage, size = 13)
            }
            member.breakdown?.let {
                val input = stringResource(R.string.eta_count_in, it.input)
                val output = stringResource(R.string.eta_count_out, it.output)
                val cache = it.cached?.let { n -> stringResource(R.string.eta_count_cache, n) }
                EtaText(listOfNotNull(input, output, cache).joinToString("    "), size = 13, color = colors.secondary)
            }
            if (member.finished && member.tokens == null) EtaText(stringResource(R.string.eta_task_no_usage), size = 13, color = colors.secondary)
            member.assignment?.let { EtaText(it, size = 14, color = colors.secondary) }
            if (member.role == EtaTeamRole.Planning) {
                for ((role, task) in member.result?.let(::etaTeamAssignments).orEmpty()) {
                    EtaText(stringResource(role.label) + " · " + task)
                }
            } else member.result?.let { SelectionContainer { EtaText(it) } }
            member.cancel?.let { EtaPill(stringResource(R.string.eta_run_stop), icon = EtaIcon.Stop, onClick = it) }
            if (member.state == EtaTeamState.Failed && progress.dispatch != null && !model.running) {
                EtaText(stringResource(R.string.eta_team_retry_detail), size = 13, color = colors.secondary)
                EtaPill(stringResource(R.string.eta_team_retry_role), icon = EtaIcon.Retry,
                    modifier = Modifier.fillMaxWidth().testTag("eta_team_retry_${member.role.name}"),
                    enabled = model.canChooseOptions && model.accessSelection.allowsSending && !model.checkingAccess) {
                    model.retryTeamMember(member.role)
                }
            }
        }
    }
}
