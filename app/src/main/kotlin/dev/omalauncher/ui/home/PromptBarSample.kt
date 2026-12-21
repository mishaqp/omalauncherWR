package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize

@Composable
internal fun PromptBarSample(style: PromptBarStyle) {
    val look = style.look
    Row(Modifier.fillMaxWidth().testTag("prompt_bar_sample").heightIn(min = PromptBarHeight)
        .then(look.frame(false)).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(stringResource(R.string.prompt_agent), Modifier.widthIn(max = 88.dp),
            style = look.style(look.accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Symbol(Glyph.ChevronDown, look.muted, Modifier.padding(start = 4.dp, end = 10.dp))
        BasicText(stringResource(R.string.prompt_hint_apps), Modifier.weight(1f),
            style = look.style(look.muted, TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
        MicIcon(look.text)
    }
}
