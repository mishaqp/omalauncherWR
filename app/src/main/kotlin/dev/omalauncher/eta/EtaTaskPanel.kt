package dev.omalauncher.eta

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.omalauncher.R
import dev.omalauncher.Runtime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private fun EtaRunOutcome?.taskLabel() = when (this) {
    EtaRunOutcome.Completed -> R.string.eta_chat_status_ready
    EtaRunOutcome.Failed -> R.string.eta_chat_progress_failed
    EtaRunOutcome.Paused -> R.string.eta_chat_progress_paused
    EtaRunOutcome.Stopped -> R.string.eta_chat_progress_stopped
    EtaRunOutcome.NeedsInput -> R.string.eta_chat_status_wait_short
    null -> R.string.eta_tasks_queued
}

private fun EtaChatModel.requiresInput() = localApproval != null || pendingCapture != null || etaWorkspacePending(this)

private fun EtaChatModel.taskLabel(): Int = when {
    requiresInput() -> R.string.eta_chat_status_wait_short
    taskQueued -> R.string.eta_tasks_queued
    else -> cards.lastOrNull { it.status == EtaToolStatus.Running }?.activityLabel()
        ?: if (telemetry?.phase == EtaPhase.FirstText) R.string.eta_chat_model_replying else R.string.eta_chat_status_running
}

@Composable
private fun taskElapsed(millis: Long): String {
    val seconds = millis.coerceAtLeast(0L) / 1000
    return if (seconds >= 60) stringResource(R.string.eta_run_time_format, seconds / 60, seconds % 60)
    else stringResource(R.string.eta_run_seconds_format, seconds)
}

@Composable
private fun taskTime(running: Boolean): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(lifecycle, running) {
        if (running) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                delay(1_000)
            }
        }
    }
    return now
}

@Composable
private fun taskStatus(task: EtaActiveTask, now: Long, modifier: Modifier) {
    val model = task.model
    val operation by remember(model) { derivedStateOf { model.taskLabel() } }
    val start by remember(model) { derivedStateOf { model.telemetry?.began } }
    val progress by remember(task) { derivedStateOf {
        val steps = model.messages.lastOrNull { it.artifactTurnId == task.record.turn && it.role == "user" }?.turnPlan?.steps
        if (steps.isNullOrEmpty()) null else "${steps.count { it.status == EtaPlanStatus.Done }}/${steps.size}"
    } }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        EtaText(stringResource(operation), Modifier.weight(1f, fill = false), size = 13, strong = true, maxLines = 1)
        progress?.let { EtaText(it, size = 12, maxLines = 1) }
        start?.let { EtaText(taskElapsed(now - it), size = 12, color = etaUi.secondary, maxLines = 1) }
    }
}

@Composable
internal fun EtaTaskCapsule(modifier: Modifier = Modifier) {
    val tasks = EtaTasks.active
    val last = EtaTasks.last
    if (tasks.isEmpty() && last == null) return
    val context = LocalContext.current
    val task = tasks.firstOrNull { it.model.requiresInput() }
        ?: tasks.lastOrNull { it.model == EtaTasks.current && !it.model.taskQueued }
        ?: tasks.lastOrNull { !it.model.taskQueued } ?: tasks.firstOrNull()
    val finish = EtaTasks.lastAt
    var showEnd by remember(finish) { mutableStateOf(SystemClock.elapsedRealtime() - finish < 5_000) }
    LaunchedEffect(finish) {
        delay((finish + 5_000 - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        showEnd = false
    }
    if (task == null && !showEnd) return
    val now = taskTime(task != null)
    val shape = RoundedCornerShape(18.dp)
    EtaChatColors(rememberEtaAppearance().copy(monochrome = true), isSystemInDarkTheme()) {
        val stop = stringResource(R.string.eta_run_stop)
        Row(modifier.widthIn(max = 250.dp).testTag("eta_task_capsule").clip(shape)
            .background(etaUi.surface).border(1.dp, etaUi.outline, shape), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f, fill = false).clickable(role = Role.Button) {
                if (task != null) EtaTasks.fullscreen(context, task.model)
                else if (last != null) EtaTasks.show(context, last)
            }.heightIn(min = 36.dp).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                EtaText(stringResource(R.string.eta_chat_assistant), size = 13, color = etaUi.accent, strong = true)
                if (task != null) {
                    val executing = tasks.count { !it.model.taskQueued }
                    EtaText(if (executing == tasks.size) executing.toString() else "$executing/${tasks.size}", size = 13, strong = true)
                    taskStatus(task, now, Modifier.weight(1f, fill = false))
                } else if (last != null) {
                    EtaText(stringResource(last.outcome.taskLabel()), size = 13, maxLines = 1, strong = true,
                        color = if (last.outcome == EtaRunOutcome.Failed) etaUi.danger else etaUi.text)
                    EtaText(taskElapsed(last.duration), size = 12, color = etaUi.secondary)
                }
            }
            if (task != null) Box(Modifier.size(36.dp).semantics { contentDescription = stop }
                .clickable(role = Role.Button) { task.model.cancel() }, contentAlignment = Alignment.Center) {
                EtaMark(EtaIcon.Stop, etaUi.danger, Modifier.size(15.dp))
            }
        }
    }
}

@Composable
internal fun EtaTaskManager(runtime: Runtime, onClose: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(runtime) { EtaTasks.load(context.applicationContext, runtime) }
    val model = EtaTasks.current
    val owner = remember(model, model?.config, model?.consoleAgent, model?.profileMissing) { model?.let(EtaTasks::owner) }
    val scope = rememberCoroutineScope()
    var redrafting by remember(owner) { mutableStateOf(false) }
    var changed by remember(owner) { mutableStateOf(false) }
    val active = EtaTasks.active
    val now = taskTime(active.isNotEmpty())
    val history = remember(EtaTasks.records, owner) { EtaTasks.records.filter { it.owner == owner && it.outcome != null } }
    val dates = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    EtaMobileSheet(stringResource(R.string.eta_run_channel), onClose, secure = true) {
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().testTag("eta_task_manager"),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EtaText(stringResource(R.string.eta_tasks_limit), Modifier.weight(1f), size = 15, strong = true)
                    EtaPill(stringResource(R.string.eta_chat_new), primary = true, icon = EtaIcon.Plus) {
                        val fresh = EtaTasks.newChat(context, runtime, model?.taskSeed() ?: EtaChatSeed())
                        onClose()
                        EtaTasks.fullscreen(context, fresh)
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (n in 1..4) EtaPill(n.toString(), selected = EtaTasks.limit == n, modifier = Modifier.weight(1f)) {
                        EtaTasks.setLimit(context, n)
                    }
                }
                EtaPill(stringResource(R.string.eta_tasks_unlimited), selected = EtaTasks.limit == 0,
                    modifier = Modifier.padding(top = 6.dp).fillMaxWidth()) { EtaTasks.setLimit(context, 0) }
                if (EtaTasks.limit == 0) EtaText(stringResource(R.string.eta_tasks_adaptive), Modifier.padding(top = 6.dp),
                    size = 13, color = etaUi.secondary)
            }
            items(active, key = { it.record.turn }) { task ->
                val chat = task.model
                val title by remember(task, owner) { derivedStateOf {
                    if (task.record.owner != owner) null else chat.messages.lastOrNull {
                        it.role == "user" && it.artifactTurnId == task.record.turn
                    }?.text?.take(100) ?: chat.conversations.firstOrNull { it.id == chat.sessionId }?.title
                } }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(etaUi.raised),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable(role = Role.Button) {
                        onClose()
                        EtaTasks.fullscreen(context, chat)
                    }.padding(12.dp)) {
                        EtaText(title?.takeIf(String::isNotBlank) ?: dates.format(Date(task.record.created)), size = 14, maxLines = 1)
                        taskStatus(task, now, Modifier.fillMaxWidth())
                    }
                    EtaIconButton(EtaIcon.Stop, stringResource(R.string.eta_run_stop), onClick = { chat.cancel() })
                }
            }
            if (active.isEmpty() && history.isEmpty()) item {
                EtaText(stringResource(R.string.eta_tasks_empty), color = etaUi.secondary, size = 14)
            }
            if (changed) item { EtaText(stringResource(R.string.eta_chat_history_changed), color = etaUi.danger, size = 13) }
            if (history.isNotEmpty()) item { EtaText(stringResource(R.string.eta_chat_history), strong = true) }
            items(history, key = { it.turn }) { record ->
                val same = model?.takeIf { it.sessionId == record.sessionId && it.historyTarget == record.target }
                val draft = if (record.outcome == EtaRunOutcome.Completed && same != null && !same.running && !same.hasInterruptedRun)
                    same.taskDraft(record.turn) else null
                val title = if (record.target == model?.historyTarget) model?.conversations?.firstOrNull { it.id == record.sessionId }?.title else null
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable(role = Role.Button) {
                        onClose()
                        EtaTasks.show(context, record)
                    }.padding(vertical = 6.dp)) {
                        EtaText(draft?.text ?: title?.takeIf(String::isNotBlank) ?: stringResource(record.outcome.taskLabel()),
                            maxLines = 1, size = 14, strong = true)
                        EtaText(listOf(dates.format(Date(record.created)), stringResource(record.outcome.taskLabel()),
                            taskElapsed(record.duration)).joinToString(" · "), size = 12, color = etaUi.secondary)
                    }
                    if (record.repeatable && record.outcome == EtaRunOutcome.Completed && (same == null || draft != null)) {
                        EtaPill(stringResource(R.string.eta_tasks_redraft), enabled = !redrafting) {
                            if (!redrafting) scope.launch {
                                redrafting = true
                                val fresh = EtaTasks.redraft(context, runtime, record)
                                redrafting = false
                                changed = fresh == null
                                if (fresh != null) {
                                    onClose()
                                    EtaTasks.fullscreen(context, fresh)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun EtaChatModel.taskSeed() = EtaChatSeed(
    localChat = consoleAgent?.let { EtaLocalChat(agent = it, settings = consoleSettings) },
    profileKey = config?.conversationKey,
    workspace = workspace,
)
