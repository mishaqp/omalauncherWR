package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.eta.EtaIcon
import dev.omalauncher.eta.EtaMark
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize

internal fun barOccupied(agent: Boolean, eta: Boolean, mic: Boolean, managerWidth: Dp,
    typing: Boolean = false, submitWidth: Dp = 0.dp): Int =
    76 + (if (agent) managerWidth.value.toInt() else 0) + (if (eta) 40 else 0) +
        (if (mic) 48 else 0) + (if (typing) 32 + submitWidth.value.toInt() else 0)

@Composable
internal fun PromptBarSample(style: PromptBarStyle) {
    val look = style.look
    val design = style.design
    val runtime = (LocalContext.current.applicationContext as? App)?.runtime
    val entries = if (runtime != null) rememberEtaEntries(runtime) else LocalEtaEntries.current
    val showEta = design.eta && EtaEntry.Panel in entries
    val agentWidth = with(LocalDensity.current) {
        (LocalWindowInfo.current.containerSize.width.toDp() * .21f).coerceIn(48.dp, 120.dp)
    }
    val occupied = barOccupied(design.agent, showEta, design.mic, agentWidth)
    BarSurface(Modifier.fillMaxWidth().testTag("prompt_bar_sample"), look, design, occupied) { slots ->
        Row(Modifier.fillMaxWidth().heightIn(min = design.height.dp)
            .padding(start = if (slots.left.isEmpty() && !design.agent && !showEta) 12.dp else 2.dp,
                end = if (!design.mic && slots.right.isEmpty() && slots.more.isEmpty()) 12.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BarButtons(slots.left, look.text, design.animation, null)
            if (showEta) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                EtaMark(EtaIcon.Chat, look.text, Modifier.size(20.dp))
            }
            if (design.agent) Row(Modifier.widthIn(max = agentWidth).padding(start = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BasicText(runtime?.agents?.default?.bin ?: stringResource(R.string.prompt_agent), Modifier.weight(1f, fill = false),
                    style = look.style(look.accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Symbol(Glyph.ChevronDown, look.muted, Modifier.padding(start = 4.dp))
            }
            BasicText(stringResource(R.string.prompt_hint_apps), Modifier.weight(1f).padding(vertical = 12.dp),
                style = look.style(look.muted, TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BarOverflow(slots.more, look.text, design.animation, null)
            if (design.mic) Box(Modifier.size(PromptBarHeight), contentAlignment = Alignment.Center) { MicIcon(look.text) }
            BarButtons(slots.right, look.text, design.animation, null)
        }
    }
}
