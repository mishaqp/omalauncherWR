package dev.omalauncher.eta

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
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
import androidx.compose.runtime.key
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
import androidx.compose.ui.semantics.clearAndSetSemantics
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

internal fun EtaRunOutcome?.taskLabel() = when (this) {
    EtaRunOutcome.Completed -> R.string.eta_chat_status_ready
    EtaRunOutcome.Failed -> R.string.eta_chat_progress_failed
    EtaRunOutcome.Paused -> R.string.eta_chat_progress_paused
    EtaRunOutcome.Stopped -> R.string.eta_chat_progress_stopped
    EtaRunOutcome.NeedsInput -> R.string.eta_chat_status_wait_short
    null -> R.string.eta_tasks_queued
}

private fun EtaChatModel.requiresInput() = localApproval?.blocking == true || pendingCapture != null || etaWorkspacePending(this)

private fun EtaChatModel.taskLabel(): Int = when {
    requiresInput() -> R.string.eta_chat_status_wait_short
    taskQueued -> R.string.eta_tasks_queued
    else -> apiControl?.phase?.label() ?: cards.lastOrNull { it.status == EtaToolStatus.Running }?.activityLabel()
        ?: if (telemetry?.phase == EtaPhase.FirstText) R.string.eta_chat_model_replying else R.string.eta_chat_status_running
}

@Composable
private fun taskElapsed(millis: Long): String {
    val seconds = millis.coerceAtLeast(0L) / 1000
    return if (seconds >= 60) stringResource(R.string.eta_run_time_format, seconds / 60, seconds % 60)
    else stringResource(R.string.eta_run_seconds_format, seconds)
}

@Composable
internal fun taskTime(running: Boolean): Long {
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
internal fun EtaActiveTask.signalAt(now: Long): EtaTaskSignal? =
    remember(this, now) { derivedStateOf { health.status(now) } }.value

@Composable
internal fun EtaTaskSignal.label(): String = stringResource(when (this) {
    EtaTaskSignal.Quiet -> R.string.eta_task_quiet
    EtaTaskSignal.Offline -> R.string.eta_personal_offline
    EtaTaskSignal.Waiting -> R.string.eta_queue_waiting_network
    EtaTaskSignal.Reconnecting -> R.string.eta_task_reconnecting
    EtaTaskSignal.Online -> R.string.eta_task_network_back
    EtaTaskSignal.Resumed -> R.string.eta_task_reply_back
})

@Composable
private fun DenseTaskStatus(task: EtaActiveTask, modifier: Modifier) {
    val model = task.model
    val operation by remember(model) { derivedStateOf { model.taskLabel() } }
    val start by remember(model) { derivedStateOf { model.telemetry?.began } }
    val now = taskTime(true)
    val signal = task.signalAt(now)
    val label = signal?.label() ?: stringResource(operation)
    val elapsed = start?.let { taskElapsed(now - it) }
    val showState = signal != null || model.etaWaitingForInput() || model.taskQueued
    EtaText(if (showState) label else elapsed ?: label, modifier.clearAndSetSemantics {
        contentDescription = if (elapsed == null) label else "$label, $elapsed"
    }, size = 12, maxLines = 1)
}

@Composable
internal fun TaskStatus(task: EtaActiveTask, modifier: Modifier, compact: Boolean = false) {
    val model = task.model
    val operation by remember(model) { derivedStateOf { model.taskLabel() } }
    val start by remember(model) { derivedStateOf { model.telemetry?.began } }
    val streaming by remember(model) { derivedStateOf { model.streamed.isNotBlank() } }
    val progress by remember(task) { derivedStateOf {
        val steps = etaTaskRequest(model.messages, task.record.turn)?.turnPlan?.steps
        if (steps.isNullOrEmpty()) null else "${steps.count { it.status == EtaPlanStatus.Done }}/${steps.size}"
    } }
    val now = taskTime(true)
    val signal = task.signalAt(now)
    val waiting = model.requiresInput() || signal == EtaTaskSignal.Quiet
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!compact) {
            when {
                waiting -> EtaMark(EtaIcon.Alert, etaUi.text, Modifier.size(15.dp))
                model.taskQueued -> EtaMark(EtaIcon.Clock, etaUi.secondary, Modifier.size(15.dp))
                else -> Box(Modifier.size(7.dp).background(etaUi.text, CircleShape))
            }
        }
        val label = signal?.label() ?: if (compact) stringResource(operation) else etaRunningStatus(
            model, plan = null, waiting = waiting, streaming = streaming)
        EtaText(label,
            Modifier.weight(1f, fill = !compact), size = 13, color = if (compact || waiting) etaUi.text else etaUi.secondary,
            strong = compact, maxLines = if (compact) 1 else 2)
        progress?.let { EtaText(it, size = 12, maxLines = 1) }
        start?.let { EtaText(taskElapsed(now - it), size = 12, color = etaUi.secondary, maxLines = 1) }
    }
}

@Composable
private fun TaskStop(task: EtaActiveTask) {
    val stop = stringResource(R.string.eta_run_stop)
    val onStop = etaStopTaskAction(task)
    Box(Modifier.size(40.dp).testTag("eta_task_stop").clip(CircleShape).semantics { contentDescription = stop }
        .clickable(role = Role.Button, onClick = onStop), contentAlignment = Alignment.Center) {
        Box(Modifier.size(25.dp).background(etaUi.text, CircleShape), contentAlignment = Alignment.Center) {
            EtaMark(EtaIcon.Stop, etaUi.background, Modifier.size(13.dp))
        }
    }
}

internal fun etaCapsuleRemaining(now: Long, finishedAt: Long) = (5_000 - (now - finishedAt)).coerceIn(0, 5_000)

@Composable
internal fun EtaTaskSlot(empty: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    val active = EtaTasks.active.isNotEmpty()
    val finish = EtaTasks.lastAt
    if (!active && EtaTasks.last == null) return empty()
    var remaining by remember(finish) { mutableStateOf(etaCapsuleRemaining(SystemClock.elapsedRealtime(), finish) > 0) }
    if (!active && remaining) LaunchedEffect(finish) {
        delay(etaCapsuleRemaining(SystemClock.elapsedRealtime(), finish))
        remaining = false
    }
    val transition = remember { MutableTransitionState(false) }
    transition.targetState = active || remaining
    if (!transition.targetState && !transition.currentState && transition.isIdle) return empty()
    AnimatedVisibility(transition, enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 12 },
        exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 12 }) {
        content()
    }
}

internal fun etaTaskForShortcut(): EtaActiveTask? {
    val tasks = EtaTasks.active
    return tasks.firstOrNull { it.model.apiControl?.phase == EtaControlPhase.Manual }
        ?: tasks.firstOrNull { it.model.requiresInput() }
        ?: tasks.lastOrNull { it.model == EtaTasks.current && !it.model.taskQueued }
        ?: tasks.lastOrNull { !it.model.taskQueued } ?: tasks.firstOrNull()
}

@Composable
internal fun EtaTaskCapsule(modifier: Modifier = Modifier) {
    val tasks = EtaTasks.active
    val last = EtaTasks.last
    val context = LocalContext.current
    val task = etaTaskForShortcut()
    if (task == null && last == null) return
    EtaChatColors(rememberEtaAppearance().copy(monochrome = true), isSystemInDarkTheme()) {
        val multiple = etaOffersTaskSwitch(tasks.size)
        val viewer = EtaTasks.current
        var choose by remember(multiple, viewer) { mutableStateOf(false) }
        if (choose) EtaTaskChooser(viewer, includeCurrent = true) { choose = false }
        val open: () -> Unit = when {
            multiple -> { { choose = true } }
            task != null -> etaOpenTaskAction(task, viewer) {}
            else -> { { if (last != null && last == EtaTasks.last) EtaTasks.show(context, last) } }
        }
        val label = stringResource(if (multiple) R.string.eta_task_switch else R.string.eta_surface_expand)
        BoxWithConstraints(modifier.widthIn(max = 254.dp).testTag("eta_task_capsule").clip(CircleShape)
            .background(etaUi.surface).border(1.dp, etaUi.outline, CircleShape)) {
            val dense = maxWidth < 168.dp
            val tiny = maxWidth < 125.dp
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f, fill = false).clickable(role = Role.Button, onClickLabel = label, onClick = open)
                    .widthIn(min = 54.dp).heightIn(min = 40.dp).padding(start = if (tiny) 8.dp else 12.dp, end = if (task == null) 12.dp else 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (task != null) {
                        val executing = tasks.count { !it.model.taskQueued && it.model.apiControl?.canResume != true }
                        val count = if (tiny || executing == tasks.size) tasks.size.toString() else "$executing/${tasks.size}"
                        if (task.model.requiresInput()) EtaMark(EtaIcon.Alert, etaUi.text, Modifier.size(15.dp))
                        else if (multiple) EtaMark(EtaIcon.Models, etaUi.text, Modifier.size(15.dp))
                        else Box(Modifier.size(7.dp).background(etaUi.text, CircleShape))
                        if (multiple || tiny) Crossfade(count, animationSpec = tween(160), label = "taskCount") {
                            EtaText(it, size = 12, strong = true, maxLines = 1)
                        }
                        if (!dense) TaskStatus(task, Modifier.weight(1f, fill = false), compact = true)
                        else if (!tiny) DenseTaskStatus(task, Modifier.weight(1f, fill = false))
                    } else if (last != null) {
                        EtaMark(if (last.outcome == EtaRunOutcome.Completed) EtaIcon.Check else EtaIcon.Info,
                            etaUi.text, Modifier.size(15.dp))
                        EtaText(stringResource(last.outcome.taskLabel()), Modifier.weight(1f, fill = false), size = 13, maxLines = 1, strong = true)
                        if (!dense) EtaText(taskElapsed(last.duration), size = 12, color = etaUi.secondary)
                    }
                }
                if (task != null) key(task) {
                    if (!dense) EtaTaskControl(task.model, capsule = true)
                    TaskStop(task)
                }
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
    var showHistory by rememberSaveable(owner) { mutableStateOf(false) }
    var showLimit by rememberSaveable { mutableStateOf(false) }
    var showTeam by remember(model, owner) { mutableStateOf(false) }
    val active = EtaTasks.active
    val queued = active.count { it.model.taskQueued }
    val history = remember(EtaTasks.records, owner) { EtaTasks.records.filter { it.owner == owner && it.outcome != null } }
    val dates = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val title = stringResource(R.string.eta_ws_tasks)
    val secure = if (active.isNotEmpty() || history.isNotEmpty()) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = secure)) {
        Box(Modifier.fillMaxSize().background(etaUi.background).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 620.dp).fillMaxSize().testTag("eta_task_manager").semantics { paneTitle = title }) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TaskButton(EtaIcon.Collapse, R.string.eta_chat_back, action = onClose)
                    EtaText(title, Modifier.padding(start = 4.dp).weight(1f).semantics { heading() }, size = 21,
                        strong = true, maxLines = 1)
                    TaskButton(EtaIcon.NewChat, R.string.eta_chat_new, Modifier.testTag("eta_tasks_new")) {
                        val fresh = EtaTasks.newChat(context, runtime, model?.taskSeed() ?: EtaChatSeed())
                        onClose()
                        EtaTasks.fullscreen(context, fresh)
                    }
                    TaskButton(EtaIcon.Settings, R.string.eta_tasks_limit, Modifier.testTag("eta_tasks_limit"), showLimit) {
                        showLimit = !showLimit
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).clip(RoundedCornerShape(16.dp))
                    .background(etaUi.surface).padding(4.dp).selectableGroup()) {
                    for (historyTab in listOf(false, true)) {
                        val selected = showHistory == historyTab
                        val fill by animateColorAsState(if (selected) etaUi.raised else Color.Transparent, tween(150))
                        Row(Modifier.weight(1f).testTag(if (historyTab) "eta_tasks_history" else "eta_tasks_active")
                            .clip(RoundedCornerShape(12.dp)).background(fill)
                            .selectable(selected, role = Role.Tab) { showHistory = historyTab }
                            .heightIn(min = 40.dp).padding(horizontal = 6.dp, vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically) {
                            EtaText(stringResource(if (historyTab) R.string.eta_tasks_history else R.string.eta_tasks_active),
                                Modifier.weight(1f, fill = false), size = 14, strong = selected,
                                color = if (selected) etaUi.text else etaUi.secondary, maxLines = 2)
                            if (!historyTab) EtaText((active.size - queued).toString(), size = 13, color = etaUi.secondary)
                        }
                    }
                }
                val scroll = rememberLazyListState()
                LaunchedEffect(showLimit, showHistory) { scroll.scrollToItem(0) }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroll, contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (showLimit) item(key = "limits") { TaskLimits() }
                    if (changed) item(key = "changed") {
                        EtaText(stringResource(R.string.eta_chat_history_changed), color = etaUi.danger, size = 13)
                    }
                    if (!showHistory) {
                        if (model != null && model.canRequestTeam()) item(key = "team") {
                            EtaActionRow(stringResource(R.string.eta_team), EtaIcon.Models,
                                modifier = Modifier.testTag("eta_tasks_team")) { showTeam = true }
                        }
                        if (active.isEmpty()) item(key = "idle") {
                            TaskEmpty(R.string.eta_tasks_idle, EtaIcon.Clock)
                        }
                        if (queued > 0) item(key = "queued") {
                            EtaText(stringResource(R.string.eta_tasks_queued) + " · $queued", size = 13, color = etaUi.secondary)
                        }
                        items(active, key = { it.record.turn }) { task ->
                            val chat = task.model
                            val label = task.switchLabel(model)
                            val openChat = etaOpenTaskAction(task, model, onClose)
                            Column(Modifier.fillMaxWidth().clip(EtaShapes.control).background(etaUi.surface)) {
                                Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = openChat)
                                        .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        EtaText(label, size = 15, strong = true, maxLines = 2)
                                        TaskStatus(task, Modifier.fillMaxWidth())
                                    }
                                    EtaTaskControl(chat, capsule = false)
                                    TaskStop(task)
                                }
                                if (task.canPreview(model)) {
                                    Box(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                                        EtaTaskOverview(chat, onOpenChat = openChat)
                                    }
                                }
                            }
                        }
                    } else {
                        if (history.isEmpty()) item(key = "empty") { TaskEmpty(R.string.eta_tasks_empty, EtaIcon.Clock) }
                        items(history, key = { it.turn }) { record ->
                            val same = model?.takeIf { it.sessionId == record.sessionId && it.historyTarget == record.target }
                            val draft = if (record.outcome == EtaRunOutcome.Completed && same != null && !same.running && !same.hasInterruptedRun)
                                same.taskDraft(record.turn) else null
                            val heading = if (record.target == model?.historyTarget)
                                model?.conversations?.firstOrNull { it.id == record.sessionId }?.title else null
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(etaUi.surface)
                                .padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable(role = Role.Button) {
                                    onClose()
                                    EtaTasks.show(context, record)
                                }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    EtaText(draft?.text ?: heading?.takeIf(String::isNotBlank) ?: stringResource(record.outcome.taskLabel()),
                                        maxLines = 2, size = 15, strong = true)
                                    EtaText(listOf(stringResource(record.outcome.taskLabel()), taskElapsed(record.duration),
                                        dates.format(Date(record.created))).joinToString(" · "), size = 12, color = etaUi.secondary)
                                    record.proof?.let { proof ->
                                        EtaText(proof.summary(context), size = 12, color = if (proof.needsReview) etaUi.danger else etaUi.secondary)
                                    }
                                }
                                if (record.repeatable && record.outcome == EtaRunOutcome.Completed && (same == null || draft != null)) {
                                    TaskButton(EtaIcon.NewChat, R.string.eta_tasks_redraft) {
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
        }
        if (showTeam && model != null) EtaTeamSheet(model) { showTeam = false }
    }
}

@Composable
private fun TaskEmpty(label: Int, icon: EtaIcon) {
    Column(Modifier.fillMaxWidth().padding(vertical = 44.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EtaMark(icon, etaUi.secondary, Modifier.size(26.dp))
        EtaText(stringResource(label), color = etaUi.secondary, size = 15)
    }
}

@Composable
private fun TaskButton(icon: EtaIcon, label: Int, modifier: Modifier = Modifier, selected: Boolean = false, action: () -> Unit) {
    val description = stringResource(label)
    Box(modifier.size(44.dp).clip(CircleShape).background(if (selected) etaUi.raised else Color.Transparent)
        .semantics { contentDescription = description }.clickable(role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center) {
        EtaMark(icon, etaUi.text, Modifier.size(20.dp))
    }
}

@Composable
internal fun TaskLimits(showTitle: Boolean = true) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showTitle) EtaText(stringResource(R.string.eta_tasks_limit), size = 15, strong = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (n in 1..4) EtaPill(n.toString(), selected = EtaTasks.limit == n, modifier = Modifier.weight(1f)) {
                EtaTasks.setLimit(context, n)
            }
        }
        EtaPill(stringResource(R.string.eta_control_adaptive), selected = EtaTasks.limit == 0,
            modifier = Modifier.fillMaxWidth()) { EtaTasks.setLimit(context, 0) }
        if (EtaTasks.limit == 0) EtaText(stringResource(R.string.eta_tasks_adaptive), size = 13, color = etaUi.secondary)
    }
}


private fun EtaChatModel.taskSeed() = EtaChatSeed(
    localChat = consoleAgent?.let { EtaLocalChat(agent = it, settings = consoleSettings) },
    profileKey = config?.conversationKey,
    workspace = workspace,
)
