package dev.omalauncher.eta

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaSettingsScreen(
    model: EtaChatModel,
    visible: Boolean,
    onAppearance: () -> Unit,
    onProviders: () -> Unit,
    onAgents: () -> Unit,
    onWorkspace: () -> Unit,
    onWork: (EtaWorkPanel) -> Unit,
    onOptions: () -> Unit,
    onPermissions: () -> Unit,
    onWorkshop: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    BackHandler(visible, onBack = onClose)
    AnimatedVisibility(visible, enter = slideInHorizontally(tween(207)) { it * direction } + fadeIn(tween(120)),
        exit = slideOutHorizontally(tween(172)) { it * direction } + fadeOut(tween(128))) {
        val context = LocalContext.current
        val title = stringResource(R.string.eta_chat_drawer_settings)
        val items = rememberLazyListState()
        val collapsed by remember { derivedStateOf { items.firstVisibleItemIndex > 0 } }
        var parallel by rememberSaveable { mutableStateOf(false) }
        var entries by rememberSaveable { mutableStateOf(false) }
        var diagnostics by rememberSaveable { mutableStateOf(false) }
        val canConfigure = model.canChooseOptions
        val colors = etaUi
        LaunchedEffect(context) { EtaTasks.initialize(context) }
        Column(Modifier.fillMaxSize().testTag("eta_settings").background(colors.background)
            .semantics { paneTitle = title }.pointerInput(Unit) { detectTapGestures {} },
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 6.dp),
                contentAlignment = Alignment.CenterStart) {
                val dismiss = stringResource(R.string.eta_chat_back)
                Box(Modifier.size(48.dp).clip(CircleShape).testTag("eta_settings_back")
                    .semantics { contentDescription = dismiss }.clickable(role = Role.Button, onClick = onClose),
                    contentAlignment = Alignment.Center) {
                    if (collapsed) Box(Modifier.size(36.dp).background(colors.raised, CircleShape))
                    EtaMark(EtaIcon.Collapse, colors.text, Modifier.size(21.dp))
                }
                androidx.compose.animation.AnimatedVisibility(collapsed, modifier = Modifier.align(Alignment.Center),
                    enter = fadeIn(tween(120)), exit = fadeOut(tween(80))) {
                    EtaText(title, Modifier.padding(horizontal = 48.dp).semantics { heading() }, size = 17, strong = true, maxLines = 1)
                }
            }
            LazyColumn(Modifier.widthIn(max = 680.dp).fillMaxWidth().weight(1f).testTag("eta_settings_list"),
                state = items, contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item("title") {
                    EtaText(title, Modifier.padding(horizontal = 12.dp).semantics { heading() }, size = 27)
                }
                item("execution") {
                    val enabled by EtaTasks.unlimited.collectAsState()
                    SettingsGroup(R.string.eta_control_execution) {
                        EtaSettingsToggle(stringResource(R.string.eta_tasks_unlimited), "eta_unlimited", enabled,
                            detail = stringResource(R.string.eta_control_unlimited_hint),
                            change = { EtaTasks.setUnlimited(context, it) })
                        if (enabled) EtaSettingsToggle(stringResource(R.string.eta_retry_after_restart), "eta_retry_restart",
                            EtaTasks.retryEpoch != null, detail = stringResource(R.string.eta_retry_after_restart_hint),
                            change = { EtaTasks.setRetryAfterRestart(context, it) })
                        EtaSettingsLink(R.string.eta_tasks_limit, "eta_settings_parallel",
                            detail = if (EtaTasks.limit == 0) stringResource(R.string.eta_control_adaptive) else null,
                            value = EtaTasks.limit.takeIf { it > 0 }?.toString()) { parallel = true }
                        EtaSettingsLink(R.string.eta_control_manager, "eta_settings_tasks",
                            value = EtaTasks.active.size.takeIf { it > 0 }?.toString()) { onWork(EtaWorkPanel.Tasks) }
                    }
                }
                item("agents") {
                    SettingsGroup(R.string.eta_chat_drawer_agents) {
                        EtaSettingsLink(R.string.eta_control_models, "eta_settings_agents", detail = etaCurrentModel(model),
                            enabled = canConfigure, onClick = onAgents)
                        EtaSettingsLink(R.string.eta_chat_settings, "eta_settings_providers", enabled = canConfigure, onClick = onProviders)
                        if (model.consoleAgent != null) {
                            EtaSettingsLink(R.string.eta_console_options_title, "eta_settings_console",
                                enabled = canConfigure, onClick = onOptions)
                        } else {
                            EtaReasoningControl(model, compact = false, settings = true)
                        }
                    }
                }
                item("personal") {
                    SettingsGroup(R.string.eta_control_personal) {
                        EtaSettingsLink(R.string.eta_chat_appearance, "eta_appearance_open", onClick = onAppearance)
                        val actions = rememberEtaSuggestions()
                        EtaSettingsToggle(stringResource(R.string.eta_start_quick), "eta_start_toggle", actions,
                            change = { context.setEtaSuggestions(it) })
                        EtaSettingsLink(R.string.eta_personal_title, "eta_settings_memory") { onWork(EtaWorkPanel.Personal) }
                        EtaSettingsLink(R.string.eta_control_entries, "eta_settings_entries") { entries = true }
                    }
                }
                item("tools") {
                    SettingsGroup(R.string.eta_opt_tools) {
                        EtaSettingsLink(R.string.eta_ws_title, "eta_settings_workspace", onClick = onWorkspace)
                        EtaSettingsLink(R.string.eta_chat_actions, "eta_settings_actions") { onWork(EtaWorkPanel.Actions) }
                        if (onWorkshop != null) EtaSettingsLink(R.string.eta_workshop_title, "eta_settings_owl", onClick = onWorkshop)
                    }
                }
                item("access") {
                    SettingsGroup(R.string.eta_ws_privacy) {
                        EtaPrivacySettings(model.runtime, model)
                        if (model.consoleAgent != null) EtaSettingsLink(R.string.eta_console_permission_title,
                            "eta_settings_arch", onClick = onPermissions)
                    }
                }
                item("diagnostics") {
                    SettingsGroup(R.string.eta_opt_diagnostics) {
                        EtaSettingsLink(R.string.eta_diagnostics_title, "eta_settings_diagnostics") { diagnostics = true }
                    }
                }
            }
        }
        if (diagnostics) EtaDiagnosticsSheet(onBack = { diagnostics = false }, onClose = { diagnostics = false })
        if (parallel) EtaMobileSheet(stringResource(R.string.eta_tasks_limit), onClose = { parallel = false }) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(16.dp)) {
                item { TaskLimits(showTitle = false) }
            }
        }
        if (entries) EtaLauncherEntriesSheet(model) { entries = false }
    }
}

@Composable
private fun SettingsGroup(label: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        EtaText(stringResource(label), Modifier.padding(horizontal = 13.dp).semantics { heading() },
            color = etaUi.secondary, size = 12, strong = true)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(etaUi.raised), content = content)
    }
}

@Composable
internal fun EtaSettingsLink(label: Int, tag: String, detail: String? = null, value: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val color = if (enabled) etaUi.text else etaUi.secondary
    Row(Modifier.fillMaxWidth().testTag(tag).clickable(enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 13.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            EtaText(stringResource(label), size = 15, color = color)
            if (detail != null) EtaText(detail, size = 12, color = etaUi.secondary, maxLines = 2)
        }
        if (value != null) EtaText(value, size = 13, color = etaUi.secondary, maxLines = 1)
        EtaMark(EtaIcon.Chevron, color.copy(alpha = .45f), Modifier.size(13.dp)
            .rotate(if (LocalLayoutDirection.current == LayoutDirection.Ltr) -90f else 90f))
    }
}

@Composable
internal fun EtaSettingsToggle(
    label: String, tag: String, value: Boolean, enabled: Boolean = true,
    change: (Boolean) -> Unit, detail: String? = null,
) {
    val checked = value && enabled
    val position by animateDpAsState(if (checked) 17.dp else 0.dp, tween(145), label = "Knob")
    Row(Modifier.fillMaxWidth().testTag(tag).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change)
        .heightIn(min = 48.dp).padding(horizontal = 13.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            EtaText(label, size = 15, color = if (enabled) etaUi.text else etaUi.secondary)
            if (detail != null) EtaText(detail, size = 12, color = etaUi.secondary)
        }
        Box(Modifier.size(41.dp, 24.dp).background(if (checked) etaUi.text else etaUi.secondary.copy(alpha = .36f), CircleShape)
            .padding(3.dp)) {
            Box(Modifier.offset { IntOffset(position.roundToPx(), 0) }.size(18.dp)
                .background(if (checked) etaUi.background else etaUi.secondary, CircleShape))
        }
    }
}
