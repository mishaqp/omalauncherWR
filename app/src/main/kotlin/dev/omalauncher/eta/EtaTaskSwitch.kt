package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

internal fun EtaTaskRecord.matchesActive(active: EtaTaskRecord?, id: String, entry: EtaLaunchContext, running: Boolean) =
    running && outcome == null && active === this && sessionId == id && target == entry.target

internal fun EtaTaskRecord.canPreview(viewer: String?, scope: String?, actual: String?) =
    owner == viewer && owner == actual && target == scope

internal fun EtaTaskRecord.switchPreview(rows: List<EtaMessage>, credentials: List<EtaConfig>): String? {
    val prompt = etaTaskRequest(rows, turn)?.text?.takeIf(String::isNotBlank) ?: return null
    return credentials.fold(prompt) { text, config -> config.redact(text) }.etaTextPrefix(100)
}

internal fun etaOffersTaskSwitch(count: Int) = count > 1

internal fun EtaActiveTask.canPreview(viewer: EtaChatModel?): Boolean {
    if (viewer == null || viewer.profileMissing || model.profileMissing || !EtaTasks.stillActive(this)) return false
    return record.canPreview(EtaTasks.owner(viewer), viewer.historyTarget, EtaTasks.owner(model))
}

@Composable
internal fun EtaActiveTask.switchLabel(viewer: EtaChatModel?): String {
    val label by remember(this, viewer) { derivedStateOf {
        if (canPreview(viewer)) record.switchPreview(model.messages, model.credentials) else null
    } }
    val agent = model.consoleAgent?.label ?: model.config?.provider?.label ?: stringResource(R.string.eta_task_current)
    return if (label != null) "$label · $agent" else "$agent · #$number"
}

@Composable
internal fun etaOpenTaskAction(task: EtaActiveTask, viewer: EtaChatModel?, beforeSwitch: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val previous = EtaTasks.active.firstOrNull { it.model === viewer && it !== task }
    var confirm by remember(task, previous, viewer) { mutableStateOf(false) }
    fun open() {
        if (viewer !== EtaTasks.current || !EtaTasks.stillActive(task)) return
        if (viewer !== task.model && viewer?.stopOnChatExit == true) {
            if (previous == null || !EtaTasks.stillActive(previous)) return
            if (!confirm) {
                confirm = true
                return
            }
        }
        confirm = false
        beforeSwitch()
        EtaTasks.fullscreen(context, task.model)
    }
    if (confirm && previous != null) {
        EtaSwitchConfirmation(R.string.eta_task_switch, R.string.eta_switch_leave, { confirm = false }, ::open) {
            EtaText(stringResource(R.string.eta_switch_chat_access), color = etaUi.danger, size = 14)
            EtaText(previous.switchLabel(viewer), size = 14, strong = true)
        }
    }
    return ::open
}

@Composable
internal fun etaStopTaskAction(task: EtaActiveTask): () -> Unit {
    var confirm by remember(task) { mutableStateOf(false) }
    if (confirm && EtaTasks.stillActive(task)) {
        EtaSwitchConfirmation(R.string.eta_switch_confirm_stop, R.string.eta_run_stop, { confirm = false }, {
            confirm = false
            if (EtaTasks.stillActive(task)) task.model.cancel()
        }) {
            EtaText(task.switchLabel(EtaTasks.current), size = 15, strong = true)
            TaskStatus(task, Modifier.fillMaxWidth())
        }
    }
    return { if (EtaTasks.stillActive(task)) confirm = true }
}

@Composable
private fun EtaSwitchConfirmation(title: Int, action: Int, close: () -> Unit, accept: () -> Unit, detail: @Composable () -> Unit) {
    EtaMobileSheet(stringResource(title), close, secure = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            detail()
            EtaPill(stringResource(R.string.files_cancel), modifier = Modifier.fillMaxWidth(), onClick = close)
            EtaPill(stringResource(action), modifier = Modifier.fillMaxWidth().testTag("eta_task_confirm"), onClick = accept)
        }
    }
}

@Composable
internal fun EtaTaskSwitches(model: EtaChatModel, compact: Boolean = false, beforeSwitch: () -> Unit = {}) {
    val tasks = EtaTasks.active.filter { it.model !== model }
    if (tasks.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("eta_task_switches"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!compact) EtaText(stringResource(R.string.eta_task_switch), size = 13, strong = true, color = etaUi.secondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = if (compact) PaddingValues(horizontal = 10.dp, vertical = 2.dp) else PaddingValues()) {
            items(tasks, key = { it.record.turn }) { task ->
                val width = if (tasks.size == 1) Modifier.fillParentMaxWidth()
                    else Modifier.widthIn(max = 320.dp).fillParentMaxWidth(.82f)
                EtaTaskDestination(task, model, width, beforeSwitch)
            }
        }
    }
}

@Composable
internal fun EtaTaskChooser(viewer: EtaChatModel?, includeCurrent: Boolean, close: () -> Unit) {
    val tasks = EtaTasks.active.filter { includeCurrent || it.model !== viewer }
    if (tasks.isEmpty()) return
    EtaMobileSheet(stringResource(R.string.eta_task_switch), close, secure = true) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_task_chooser"),
            contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(tasks, key = { it.record.turn }) { task ->
                EtaTaskDestination(task, viewer, Modifier.fillMaxWidth(), close)
            }
        }
    }
}

@Composable
private fun EtaTaskDestination(
    task: EtaActiveTask, viewer: EtaChatModel?, modifier: Modifier, beforeSwitch: () -> Unit,
) {
    val label = task.switchLabel(viewer)
    val action = etaOpenTaskAction(task, viewer, beforeSwitch)
    Column(modifier.heightIn(min = 48.dp).clip(EtaShapes.control).background(etaUi.raised)
        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.eta_switch_open, label), onClick = action)
        .padding(horizontal = 10.dp, vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EtaMark(if (task.model.consoleAgent == null) EtaIcon.Models else EtaIcon.Terminal,
                etaUi.accent, Modifier.size(14.dp))
            EtaText(label, Modifier.weight(1f), size = 13, strong = true, maxLines = 1)
            val angle = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 90f else -90f
            EtaMark(EtaIcon.Chevron, etaUi.secondary, Modifier.size(12.dp).rotate(angle))
        }
        TaskStatus(task, Modifier.fillMaxWidth(), compact = true)
    }
}
