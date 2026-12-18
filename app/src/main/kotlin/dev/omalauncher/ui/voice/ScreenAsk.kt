package dev.omalauncher.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.system.ScreenApps
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize

@Composable
fun AnswerCard(
    text: String,
    onOpen: () -> Unit,
    onClose: () -> Unit,
) = OverlayCard(Modifier.clickable(onClick = onOpen)) {
    BasicText(text, style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body), maxLines = ANSWER_LINES, overflow = TextOverflow.Ellipsis)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        Choice(stringResource(R.string.home_news_close), Palette.muted, onClose)
        Choice(stringResource(R.string.home_back_to_voice), Palette.accent, onOpen)
    }
}

private const val ANSWER_LINES = 8

@Composable
fun ScreenAskCard(
    app: String,
    once: String?,
    rememberEta: Boolean,
    onReply: (ScreenApps.Reply) -> Unit,
) = OverlayCard {
    BasicText(stringResource(R.string.screen_ask_title, app), style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item))
    if (once == null) {
        BasicText(stringResource(R.string.screen_ask_detail), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    } else {
        BasicText(once, Modifier.heightIn(max = 144.dp).verticalScroll(rememberScrollState()),
            style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small))
        BasicText(stringResource(if (rememberEta) R.string.eta_device_explain else R.string.screen_ask_once), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
    if (rememberEta) {
        Choice(stringResource(R.string.eta_device_remember), Palette.foreground) { onReply(ScreenApps.Reply.Always) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        Choice(stringResource(R.string.screen_ask_no), Palette.muted) { onReply(ScreenApps.Reply.No) }
        if (once == null) Choice(stringResource(R.string.screen_ask_always), Palette.foreground) { onReply(ScreenApps.Reply.Always) }
        Choice(stringResource(if (rememberEta) R.string.eta_device_once else R.string.screen_ask_allow), Palette.accent) { onReply(ScreenApps.Reply.Allow) }
    }
}

@Composable
private fun OverlayCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = LauncherStyle.shape(12.dp)
    Column(
        Modifier
            .navigationBarsPadding()
            .padding(12.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(Palette.background)
            .border(1.dp, Palette.accent, shape)
            .then(modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun Choice(
    text: String,
    color: Color,
    onClick: () -> Unit,
) = BasicText(
    text,
    Modifier.clip(LauncherStyle.shape(8.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    style = Mono.copy(color = color, fontSize = TextSize.Body),
)
