package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.home.PromptBarSettings
import dev.omalauncher.eta.EtaChatActivity
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.home.PromptBarSample

@Composable
internal fun PromptBarSection(bar: PromptBarSettings) {
    val enabled = bar.enabled
    Heading(R.string.prompt_bar_title)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        val labels = listOf(stringResource(R.string.prompt_bar_enable), stringResource(R.string.prompt_bar_disable))
        val compact = listOf(stringResource(R.string.style_on), stringResource(R.string.style_off))
        val measurer = rememberTextMeasurer()
        val padding = with(LocalDensity.current) { 14.dp.roundToPx() } * 4
        val options = if (labels.sumOf { measurer.measure(it, Mono).size.width } + padding <= constraints.maxWidth) labels else compact
        val selected = if (enabled) 0 else 1
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                stringResource(R.string.prompt_bar_scope),
                Modifier.semantics { stateDescription = compact[selected] },
                style = Mono.copy(color = Palette.muted),
            )
            Segments(options, selected) { index -> if (index != selected) bar.setVisible(index == 0) }
        }
    }
    if (!enabled) return
    val context = LocalContext.current
    val custom = bar.custom
    var editing by rememberSaveable { mutableStateOf(false) }
    if (custom != null && !editing) PromptBarSample(custom)
    FlowRow(Modifier.fillMaxWidth()) {
        BracketAction(stringResource(R.string.bar_edit), Palette.accent, Modifier.testTag("bar_edit")) { editing = true }
        BracketAction(stringResource(R.string.prompt_bar_ask), Palette.accent) {
            context.startActivity(EtaChatActivity.promptBarIntent(context))
        }
        if (custom != null) BracketAction(stringResource(R.string.prompt_bar_restore), Palette.muted) { bar.applyStyle(null) }
    }
    if (editing) BarEditor(bar) { editing = false }
}
