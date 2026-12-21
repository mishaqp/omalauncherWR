package dev.omalauncher.eta

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

internal fun etaTaskRequest(messages: List<EtaMessage>, turn: String?) = messages.lastOrNull {
    it.role == "user" && !it.liveClarification && !it.planRevision && (turn == null || it.artifactTurnId == turn)
}

internal fun etaTaskAgentLabel(
    profile: EtaConfig?, console: EtaConsoleAgent?, consoleModel: String?, team: EtaTeamProgress? = null,
) = team?.leaderLabel ?: console?.let { listOfNotNull(it.label, consoleModel).joinToString(" · ") }
    ?: profile?.let { listOf(it.provider.label, etaHeaderModelName(it.model)).joinToString(" · ") }

@Composable
internal fun rememberEtaTaskSheet(model: EtaChatModel): MutableState<Boolean> {
    val started by remember(model) { derivedStateOf { model.telemetry?.began } }
    return remember(model, started) { mutableStateOf(false) }
}

@Composable
internal fun EtaTaskOverview(
    model: EtaChatModel, onOpenChat: (() -> Unit)? = null,
    sheet: MutableState<Boolean> = rememberEtaTaskSheet(model), inlineHeight: Float? = null,
    onReview: (() -> Unit)? = null,
) {
    if (!model.ownsTaskProgress()) return
    var open by sheet
    val team = model.teamProgress
    val running = model.running
    if (!running && team == null && !open) return
    val task = EtaTasks.active.firstOrNull { it.model === model }
    val now = taskTime(task != null)
    val signal = task?.health?.status(now)
    val began by remember(model) { derivedStateOf { model.telemetry?.began } }
    val elapsed = began?.takeIf { running }?.let { DateUtils.formatElapsedTime((now - it).coerceAtLeast(0) / 1000) }
    val title = stringResource(if (running) R.string.eta_task_current else R.string.eta_run_details)
    val headline = signal?.label() ?: title
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val show = {
        focus.clearFocus()
        keyboard?.hide()
        open = true
    }
    val icon = when {
        signal == EtaTaskSignal.Quiet || signal == EtaTaskSignal.Offline -> EtaIcon.Alert
        team == null -> EtaIcon.Clock
        else -> EtaIcon.Models
    }
    if (inlineHeight != null && etaTaskFitsInline(inlineHeight)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 40.dp).testTag("eta_task_overview")
                .clip(EtaShapes.row).clickable(role = Role.Button, onClick = show).padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                EtaMark(icon, etaUi.secondary, Modifier.size(16.dp))
                EtaText(listOfNotNull(headline, elapsed).joinToString(" · "), Modifier.weight(1f), size = 12, strong = true, maxLines = 1)
                EtaMark(EtaIcon.Chevron, etaUi.secondary, Modifier.size(12.dp))
            }
            EtaTaskControl(model, capsule = true)
        }
    } else if (inlineHeight == null) {
        val report = rememberTaskUsage(model)
        val usage = report.percent?.let { stringResource(R.string.eta_codex_context_used, it) }
            ?: report.total?.let { stringResource(R.string.eta_task_tokens, it) }
        val agents = team?.let { stringResource(R.string.eta_team) + " · ${it.done}/${it.members.size}" }
        val detail = listOfNotNull(elapsed, agents, usage).joinToString("   ").takeIf { it.isNotBlank() }
        val inset = if (onOpenChat == null) Modifier.padding(horizontal = 10.dp, vertical = 2.dp) else Modifier
        EtaActionRow(headline, icon, detail, prominent = true, modifier = inset.testTag("eta_task_overview"), onClick = show)
    }
    if (open) EtaMobileSheet(title, { open = false }, secure = true) {
        val turn = remember(model, sheet) { EtaTasks.active.firstOrNull { it.model === model }?.record?.turn }
        val prompt = remember(model.messages, turn) { etaTaskRequest(model.messages, turn) }
        val plan = prompt?.turnPlan?.takeIf { it.steps.isNotEmpty() }
        val run = model.telemetry
        val waiting = model.etaWaitingForInput()
        val requestId = prompt?.requestId
        var changes by remember(requestId) { mutableStateOf(false) }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_current_task"),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item("root") {
                EtaTaskRoot(model, prompt, plan, run, waiting)
                if (signal == EtaTaskSignal.Quiet && task != null) {
                    val since = DateUtils.formatElapsedTime((now - task.health.lastProgress).coerceAtLeast(0) / 1000)
                    EtaText(stringResource(R.string.eta_task_quiet_help, since), Modifier.padding(vertical = 8.dp)
                        .testTag("eta_task_stalled"), size = 14, color = etaUi.danger)
                    if (onOpenChat == null) {
                        EtaPill(stringResource(R.string.eta_task_stop_review), modifier = Modifier.fillMaxWidth()
                            .testTag("eta_task_stop_review"), icon = EtaIcon.Stop) {
                            if (task in EtaTasks.active && model.running && !model.etaWaitingForInput() && !model.taskQueued &&
                                task.health.status(SystemClock.elapsedRealtime()) == EtaTaskSignal.Quiet) model.cancel()
                        }
                    }
                } else if (signal != null) {
                    EtaText(signal.label(), Modifier.padding(vertical = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }, size = 14, strong = true)
                }
                if (!running && model.hasInterruptedRun && onReview != null) {
                    EtaPill(stringResource(R.string.eta_recovery_review), primary = true,
                        modifier = Modifier.fillMaxWidth().testTag("eta_task_recovery")) {
                        open = false
                        onReview()
                    }
                }
                if (requestId != null && !model.profileMissing && (!running || model.cards.any { it.canInspectChanges(requestId) })) {
                    EtaActionRow(stringResource(R.string.eta_view_changes), EtaIcon.File, enabled = model.canChooseOptions,
                        modifier = Modifier.testTag("eta_task_changes")) { changes = true }
                }
                if (running) EtaTurnControls(model, plan)
                if (onOpenChat != null || waiting) {
                    EtaPill(stringResource(R.string.eta_surface_expand), modifier = Modifier.fillMaxWidth(),
                        icon = EtaIcon.Chat, primary = waiting) {
                        open = false
                        onOpenChat?.invoke()
                    }
                }
            }
            if (onOpenChat == null) item("switch") { EtaTaskSwitches(model) { open = false } }
            if (team != null) item("agents") {
                EtaTeamStatus(model, expandedByDefault = true)
            }
            item("usage") { EtaTaskUsage(model) }
            if (plan != null) item("plan") {
                EtaTaskPlan(plan)
            }
            if (model.cards.isNotEmpty()) item("activity") {
                EtaActivityPanel(model.cards, model = model, requestId = prompt?.requestId)
            }
            if (run != null) item("metrics") {
                var expanded by remember { mutableStateOf(false) }
                EtaTurnProgressLine(stringResource(R.string.eta_task_timing), expanded) { expanded = !expanded }
                if (expanded) EtaRunMetrics(run, showUsage = false)
            }
        }
        if (changes && requestId != null && model.canChooseOptions && !model.profileMissing) {
            EtaProjectChangesSheet(model, onClose = { changes = false; open = false }, onBack = { changes = false }, requestId = requestId)
        }
    }
}

@Composable
internal fun EtaTaskSwitches(model: EtaChatModel, beforeSwitch: () -> Unit = {}) {
    val tasks = EtaTasks.active.filter { it.model !== model }
    if (tasks.isEmpty()) return
    val owner = EtaTasks.owner(model)
    val context = LocalContext.current
    val title = stringResource(R.string.eta_task_switch)
    Column(Modifier.fillMaxWidth().testTag("eta_task_switches"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EtaText(title, size = 13, strong = true, color = etaUi.secondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(tasks, key = { _, task -> task.record.turn }) { index, task ->
                val chat = task.model
                val label by remember(task, owner) { derivedStateOf {
                    if (task.record.owner == owner && EtaTasks.owner(chat) == owner && !chat.profileMissing)
                        etaTaskRequest(chat.messages, task.record.turn)?.text?.take(100)?.takeIf(String::isNotBlank)
                    else null
                } }
                Column(Modifier.widthIn(min = 116.dp, max = 204.dp).heightIn(min = 48.dp)
                    .clip(EtaShapes.control).background(etaUi.raised)
                    .clickable(role = Role.Button, onClickLabel = title) {
                        if (task in EtaTasks.active) {
                            beforeSwitch()
                            EtaTasks.fullscreen(context, chat)
                        }
                    }.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    EtaText(label ?: stringResource(R.string.eta_task_current) + " · ${index + 1}", size = 14, strong = true, maxLines = 1)
                    TaskStatus(task, Modifier.fillMaxWidth(), compact = true)
                }
            }
        }
    }
}

@Composable
private fun EtaTaskRoot(
    model: EtaChatModel, prompt: EtaMessage?, plan: EtaTurnPlan?, run: EtaRunTelemetry?, waiting: Boolean,
) {
    val colors = etaUi
    val streaming by remember(model) { derivedStateOf { model.streamed.isNotBlank() } }
    val status = if (run?.outcome != null) stringResource(run.outcome.taskLabel())
        else etaRunningStatus(model, plan, waiting, streaming)
    val agent = etaTaskAgentLabel(model.config, model.consoleAgent,
        model.consoleSettings.model ?: model.consoleDefaultModel, model.teamProgress)
    Column(Modifier.fillMaxWidth().clip(EtaShapes.control).background(colors.raised).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(30.dp).background(colors.accentSoft, CircleShape), contentAlignment = Alignment.Center) {
                EtaMark(if (model.consoleAgent != null) EtaIcon.Terminal else EtaIcon.Models, colors.accent, Modifier.size(17.dp))
            }
            Column(Modifier.weight(1f)) {
                if (agent != null) EtaText(agent, size = 12, maxLines = 2, color = colors.secondary)
                EtaText(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, size = 15, strong = true,
                    color = if (run?.outcome == EtaRunOutcome.Failed) colors.danger else colors.text, maxLines = 3)
            }
            if (model.running && run?.ended == null) {
                EtaIconButton(EtaIcon.Stop, stringResource(R.string.eta_run_stop), primary = true) {
                    if (model.telemetry?.began == run?.began && model.running) model.cancel()
                }
            }
        }
        val text = prompt?.text?.takeIf { it.isNotBlank() }
        if (text != null) {
            var expanded by remember(prompt.artifactTurnId) { mutableStateOf(false) }
            EtaText(text, Modifier.fillMaxWidth().semantics {
                if (expanded) collapse { expanded = false; true } else expand { expanded = true; true }
            }.clickable(role = Role.Button) { expanded = !expanded }
                .padding(vertical = 3.dp), size = 14, maxLines = if (expanded) Int.MAX_VALUE else 3)
        }
        if (run != null) EtaRunClock(run)
    }
}

@Composable
private fun EtaTaskPlan(plan: EtaTurnPlan) {
    val done = plan.steps.count { it.status == EtaPlanStatus.Done }
    val total = plan.steps.size
    var expanded by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth().testTag("eta_current_plan")) {
        EtaTurnProgressLine(stringResource(R.string.eta_control_plan) + " · $done/$total", expanded) { expanded = !expanded }
        EtaTaskBar(done.toFloat() / total)
        if (expanded) Box(Modifier.padding(top = 6.dp)) { EtaTurnPlanSteps(plan) }
    }
}

@Composable
internal fun EtaTaskBar(fraction: Float, high: Boolean = false) {
    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(etaUi.outline).progressSemantics(fraction)) {
        Box(Modifier.fillMaxWidth(fraction).height(5.dp).background(if (high) etaUi.danger else etaUi.accent, CircleShape))
    }
}
