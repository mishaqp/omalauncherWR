package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R

@Composable
internal fun EtaActivityPanel(cards: List<EtaToolCard>, focusedTool: Int? = null) {
    for ((index, tool) in cards.withIndex()) EtaToolActivity(tool, focused = index == focusedTool)
}

@Composable
internal fun etaCheckpointLabel(name: String): String = when (name) {
    "commandExecution" -> stringResource(R.string.eta_chat_tool_command)
    "fileChange" -> stringResource(R.string.eta_chat_tool_files)
    "webSearch" -> stringResource(R.string.eta_chat_tool_search)
    else -> name
}

@Composable
internal fun EtaToolActivity(tool: EtaToolCard, focused: Boolean = false) {
    val colors = etaUi
    val color = when (tool.status) {
        EtaToolStatus.Running -> colors.accent
        EtaToolStatus.Done -> colors.success
        EtaToolStatus.Failed -> colors.danger
        else -> colors.secondary
    }
    val output = remember(tool.text) { tool.text?.takeIf(String::isNotBlank)?.let(::formatEtaToolOutput) }
    var expanded by rememberSaveable(tool.name) { mutableStateOf(false) }
    LaunchedEffect(focused) { if (focused) expanded = true }
    val action = if (output == null) Modifier else {
        val label = stringResource(if (expanded) R.string.eta_chat_tool_hide_output else R.string.eta_chat_tool_show_output)
        Modifier.clickable(role = Role.Button, onClickLabel = label) { expanded = !expanded }
    }
    val highlight = if (focused) Modifier.background(colors.accentSoft, RoundedCornerShape(9.dp)) else Modifier
    Column(Modifier.fillMaxWidth().then(highlight)) {
        Row(
            Modifier.fillMaxWidth().then(action).heightIn(min = if (output == null) 28.dp else 48.dp)
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val icon = when (tool.status) {
                EtaToolStatus.Running -> null
                EtaToolStatus.Done -> EtaIcon.Check
                EtaToolStatus.Failed -> EtaIcon.Alert
                EtaToolStatus.Stopped -> EtaIcon.Stop
                EtaToolStatus.PackageMayContinue -> EtaIcon.Clock
            }
            if (icon == null) EtaTypingIndicator() else EtaMark(icon, color, Modifier.size(14.dp))
            val label = if (tool.status == EtaToolStatus.PackageMayContinue) stringResource(tool.status.label()) else stringResource(tool.status.label(), tool.name)
            EtaText(label, Modifier.weight(1f), size = 13, color = if (tool.status == EtaToolStatus.Failed) color else colors.secondary)
            if (output != null) EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(13.dp).rotate(if (expanded) 180f else 0f))
        }
        if (expanded && output != null) {
            SelectionContainer(Modifier.fillMaxWidth().padding(start = 13.dp, end = 2.dp, bottom = 8.dp)) {
                BasicText(output, style = TextStyle(color = colors.text, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace))
            }
        }
    }
}
