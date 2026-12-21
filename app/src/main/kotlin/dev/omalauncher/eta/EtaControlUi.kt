package dev.omalauncher.eta

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@StringRes
internal fun EtaControlPhase.label(): Int? = when (this) {
    EtaControlPhase.Pausing, EtaControlPhase.TakingOver -> R.string.eta_control_finishing
    EtaControlPhase.Paused -> R.string.eta_control_paused
    EtaControlPhase.Manual -> R.string.eta_control_manual
    else -> null
}

@Composable
internal fun EtaTaskControl(model: EtaChatModel, capsule: Boolean) {
    val control = model.apiControl ?: return
    if (!model.controlAvailable) return
    if (!control.canResume && control.phase != EtaControlPhase.Active) return
    val take = control.manualAvailable && control.phase == EtaControlPhase.Active
    val resume = control.canResume
    val label = stringResource(when {
        resume -> R.string.eta_control_resume
        take -> R.string.eta_control_take
        else -> R.string.eta_control_pause
    })
    val button = if (!take) Modifier else Modifier.layout { child, bounds ->
        val max = etaTakeoverMaxWidth(bounds.maxWidth.toDp().value).dp.roundToPx().coerceIn(bounds.minWidth, bounds.maxWidth)
        val placeable = child.measure(bounds.copy(maxWidth = max))
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }
    Box(button.heightIn(min = 40.dp).clip(CircleShape).testTag("eta_task_control")
        .semantics { contentDescription = label }
        .clickable(role = Role.Button) { if (resume) model.resumeRun() else model.pauseRun(take) }
        .padding(horizontal = if (take && capsule) 5.dp else 10.dp), contentAlignment = Alignment.Center) {
        if (take) EtaText(label, size = 12, strong = true, maxLines = 1)
        else EtaMark(if (resume) EtaIcon.Resume else EtaIcon.Pause, etaUi.text, Modifier.size(19.dp))
    }
}

@Composable
internal fun EtaTurnControls(model: EtaChatModel, plan: EtaTurnPlan?) {
    val control = model.apiControl
    var editing by remember(model, model.telemetry?.began) { mutableStateOf<EtaTurnPlan?>(null) }
    val controllable = model.controlAvailable
    val editable = plan?.takeIf { model.canRevise && it.steps.any { step -> step.status == EtaPlanStatus.Pending } }
    if (controllable || editable != null) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (controllable && control != null) {
                if (control.canResume) {
                    EtaPill(stringResource(R.string.eta_control_resume), primary = true, modifier = Modifier.testTag("eta_turn_resume"),
                        icon = EtaIcon.Resume, onClick = model::resumeRun)
                } else if (control.phase == EtaControlPhase.Active) {
                    EtaPill(stringResource(R.string.eta_control_pause), icon = EtaIcon.Pause,
                        modifier = Modifier.testTag("eta_turn_pause")) { model.pauseRun(false) }
                    if (control.manualAvailable) {
                        EtaPill(stringResource(R.string.eta_control_take), modifier = Modifier.testTag("eta_turn_manual")) {
                            model.pauseRun(true)
                        }
                    }
                }
            }
            if (editable != null) {
                EtaPill(stringResource(R.string.eta_control_edit), icon = EtaIcon.NewChat, modifier = Modifier.testTag("eta_edit_plan")) {
                    editing = editable
                }
            }
        }
        if (controllable && control?.canResume == true && model.steerPending) {
            EtaText(stringResource(R.string.eta_control_pending), Modifier.padding(6.dp), size = 12, color = etaUi.secondary)
        }
    }
    editing?.let { original ->
        EtaEditPlan(original, model.canRevise && original == plan, { editing = null }) { updated ->
            if (model.revisePlan(original, updated)) editing = null
        }
    }
}

@Composable
private fun EtaEditPlan(original: EtaTurnPlan, current: Boolean, close: () -> Unit, apply: (List<String>) -> Unit) {
    val steps = remember(original) {
        mutableStateListOf<Pair<Int, String>>().apply {
            original.steps.forEachIndexed { index, step ->
                if (step.status == EtaPlanStatus.Pending) add(index to step.text)
            }
        }
    }
    fun move(id: Int, by: Int) {
        val from = steps.indexOfFirst { it.first == id }
        if (from >= 0 && from + by in steps.indices) steps.add(from + by, steps.removeAt(from))
    }
    EtaMobileSheet(stringResource(R.string.eta_control_edit), close, secure = true) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_plan_editor"),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            item {
                EtaText(stringResource(if (current) R.string.eta_control_edit_help else R.string.eta_control_stale),
                    Modifier.padding(bottom = 12.dp), size = 13, color = etaUi.secondary)
            }
            itemsIndexed(steps, key = { _, step -> step.first }) { index, (id, text) ->
                Column {
                    EtaField(text, { next ->
                        val position = steps.indexOfFirst { it.first == id }
                        if (position >= 0 && next.length <= 240 && next.none(Char::isISOControl)) steps[position] = id to next
                    }, stringResource(R.string.eta_chat_plan_next), Modifier.testTag("eta_plan_step_" + index), enabled = current)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.rotate(180f)) {
                            EtaIconButton(EtaIcon.Chevron, stringResource(R.string.eta_control_up), current && index > 0) { move(id, -1) }
                        }
                        EtaIconButton(EtaIcon.Chevron, stringResource(R.string.eta_control_down), current && index < steps.lastIndex) {
                            move(id, 1)
                        }
                        EtaIconButton(EtaIcon.Trash, stringResource(R.string.eta_chat_attach_remove, text), current) {
                            steps.removeAll { it.first == id }
                        }
                    }
                }
            }
        }
        val text = steps.map { it.second }
        val changed = original.replacePending(text)
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaPill(stringResource(R.string.eta_ws_cancel), modifier = Modifier.weight(1f), onClick = close)
            EtaPill(stringResource(R.string.eta_ws_apply), enabled = current && changed != null && changed != original,
                primary = true, modifier = Modifier.weight(1f).testTag("eta_plan_apply")) { apply(text) }
        }
    }
}

@Composable
internal fun EtaRetryOffer(model: EtaChatModel, token: EtaDeferredRetry) {
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    val view = androidx.compose.ui.platform.LocalView.current
    if (!window.isWindowFocused) return
    var shown by remember(token) { mutableStateOf(false) }
    val deadline = remember(token, shown) {
        android.os.SystemClock.elapsedRealtime() + (token.retryAt - System.currentTimeMillis()).coerceIn(5_000L, 86_400_000L)
    }
    val remaining = remainingSeconds(deadline)
    androidx.compose.runtime.LaunchedEffect(token, shown, remaining == 0L) {
        if (shown && remaining == 0L) model.claimRetry(token) { shown && window.isWindowFocused && view.isShown && view.hasWindowFocus() }
    }
    Row(Modifier.fillMaxWidth().testTag("eta_retry_offer").onGloballyPositioned {
        val bounds = it.boundsInWindow()
        shown = bounds.height > 0 && bounds.height >= it.size.height - 1 && bounds.width >= it.size.width - 1
    }, verticalAlignment = Alignment.CenterVertically) {
        EtaText(stringResource(R.string.eta_retry_in, remaining), Modifier.weight(1f), size = 13)
        EtaPill(stringResource(R.string.eta_ws_cancel)) { model.dismissRetry(token) }
    }
}
