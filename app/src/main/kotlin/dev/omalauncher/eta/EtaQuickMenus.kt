package dev.omalauncher.eta

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.R

internal fun Context.etaOpenBrowser() {
    val launch = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
    try {
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.eta_control_no_browser, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(this, R.string.eta_control_no_browser, Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun EtaModelChip(
    model: EtaChatModel,
    description: String,
    onModels: () -> Unit,
    onSelect: (EtaConfig) -> Unit,
    onAgents: () -> Unit,
    enabled: Boolean = true,
) {
    val label = etaCurrentModel(model)
    val profile = model.config
    val cli = model.consoleAgent
    val profiles = model.profiles
    val colors = etaUi
    val action = stringResource(R.string.eta_chat_select_model)
    val selectable = enabled && model.canChooseOptions
    var menu by remember(model, cli, selectable) { mutableStateOf(false) }
    var reasoning by remember(model, profile?.conversationKey, cli, selectable) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.heightIn(min = 46.dp).clip(CircleShape).testTag("eta_chat_model")
        .semantics { heading(); contentDescription = action; stateDescription = description }
        .clickable(enabled = selectable, role = Role.Button) {
            if (cli != null || profiles.isEmpty()) onModels() else menu = true
        }, contentAlignment = Alignment.Center) {
        val showProvider = maxWidth.value >= 146f * LocalDensity.current.fontScale
        Row(Modifier.alpha(if (menu) 0f else 1f).heightIn(min = 34.dp).clip(CircleShape).background(colors.raised)
            .border(.5.dp, colors.outline.copy(alpha = .7f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showProvider) {
                if (cli != null) EtaConsoleMark(cli, 15.dp)
                else if (profile != null) EtaProviderMark(profile.provider, 15.dp)
                else EtaMark(EtaIcon.Chat, colors.text, Modifier.size(14.dp))
            }
            EtaText(label, Modifier.weight(1f, fill = false), size = 13, strong = true, maxLines = 1)
            EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(11.dp))
        }
        if (menu) {
            val shape = RoundedCornerShape(20.dp)
            val pad = with(LocalDensity.current) { 4.dp.roundToPx() }
            Popup(Alignment.TopCenter, IntOffset(0, pad), onDismissRequest = { menu = false },
                properties = PopupProperties(focusable = true)) {
                Column(Modifier.width(224.dp).heightIn(max = 426.dp).testTag("eta_quick_models").clip(shape)
                    .background(colors.raised).border(.5.dp, colors.outline, shape).padding(5.dp)) {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup()) {
                        itemsIndexed(profiles) { index, item ->
                            val current = profile?.conversationKey == item.conversationKey
                            val name = remember(item, profiles) { etaComposerModelName(item, profiles) }
                            Row(Modifier.fillMaxWidth().testTag("eta_model_choice_$index").clip(EtaShapes.row)
                                .selectable(current, role = Role.RadioButton) {
                                    menu = false
                                    if (!current) onSelect(item)
                                }.heightIn(min = 40.dp).padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                EtaProviderMark(item.provider, 17.dp)
                                EtaText(name, Modifier.weight(1f), size = 13, maxLines = 2)
                                if (current) EtaMark(EtaIcon.Check, colors.text, Modifier.size(15.dp))
                            }
                        }
                    }
                    if (profile?.provider == EtaProviderId.CODEX) {
                        EtaActionRow(stringResource(R.string.eta_reasoning_title), EtaIcon.Settings,
                            detail = stringResource(profile.effectiveReasoning.label()),
                            modifier = Modifier.testTag("eta_model_reasoning")) {
                            menu = false
                            reasoning = true
                        }
                    }
                    EtaChatMoreRow(R.string.eta_chat_drawer_agents, EtaIcon.Settings, tag = "eta_model_all") {
                        menu = false
                        onAgents()
                    }
                }
            }
        }
    }
    if (reasoning && profile?.provider == EtaProviderId.CODEX) EtaReasoningPicker(model, profile) { reasoning = false }
}

@Composable
internal fun EtaModeChip(model: EtaChatModel, modifier: Modifier, onOptions: () -> Unit) {
    val cli = model.consoleAgent
    val profile = model.config
    val colors = etaUi
    val showEffort = cli == null && profile?.provider == EtaProviderId.CODEX
    val label = when {
        cli != null -> cli.label
        showEffort -> stringResource(profile.effectiveReasoning.label())
        else -> stringResource(R.string.eta_chat_access_short)
    }
    val action = stringResource(when {
        cli != null -> R.string.eta_console_options_title
        showEffort -> R.string.eta_reasoning_title
        else -> R.string.eta_ws_privacy
    })
    var access by remember(model, profile?.conversationKey) { mutableStateOf(false) }
    var reasoning by remember(model) { mutableStateOf(false) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val showIcon = maxWidth.value >= 94f * LocalDensity.current.fontScale
        Box(Modifier.heightIn(min = 44.dp).clip(CircleShape).testTag("eta_mode")
            .clickable(enabled = model.canChooseOptions, role = Role.Button, onClickLabel = action) {
                when {
                    cli != null -> onOptions()
                    showEffort -> reasoning = true
                    else -> access = true
                }
            }, contentAlignment = Alignment.Center) {
            Row(Modifier.heightIn(min = 32.dp).clip(CircleShape).background(colors.raised)
                .border(.5.dp, colors.outline, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (showIcon) EtaMark(when {
                    cli != null -> EtaIcon.Terminal
                    showEffort -> EtaIcon.Settings
                    else -> EtaIcon.Shield
                }, colors.secondary, Modifier.size(13.dp))
                EtaText(label, Modifier.weight(1f, fill = false), color = colors.text, size = 12, maxLines = 1)
                EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(10.dp))
            }
        }
    }
    if (access && !showEffort && cli == null) EtaPrivacySheet(model) { access = false }
    if (reasoning && showEffort) EtaReasoningPicker(model, profile) { reasoning = false }
}
