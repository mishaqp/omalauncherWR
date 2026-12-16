package dev.omalauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.TileContent

@Composable
internal fun WindowChoices(runtime: Runtime, select: (TileContent) -> Unit) {
    val ink = LocalWindowInk.current
    val hasLinux = runtime.wm.tile != null
    val supported = runtime.androidWindows.supported
    val rows = remember(hasLinux, supported) {
        listOf(
            TileContent.Terminal, TileContent.Files, TileContent.Music, TileContent.Web, TileContent.Android,
            TileContent.Linux, TileContent.Owl, TileContent.OwlApp, TileContent.Agent, TileContent.Folder, TileContent.Shortcut,
        ).filterNot { it == TileContent.Linux && hasLinux || it == TileContent.Android && !supported }.chunked(2)
    }
    for (row in rows) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (type in row) {
                val name = stringResource(type.title).replaceFirstChar { it.titlecase() }
                Row(
                    Modifier.weight(1f).fillMaxHeight().heightIn(min = 50.dp).clip(RoundedCornerShape(7.dp))
                        .background(ink.text.copy(alpha = .065f)).testTag("window_create_$type")
                        .clickable(role = Role.Button) { select(type) }.padding(horizontal = 9.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    WindowGlyph(type.icon, ink.accent, Modifier.size(18.dp))
                    val label = when (type) {
                        TileContent.Android, TileContent.Linux -> type.name
                        else -> name
                    }
                    BasicText(label, if (label == name) Modifier else Modifier.clearAndSetSemantics { contentDescription = name },
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = ink.text),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun WebAddress(query: String, edit: (String) -> Unit, done: (String) -> Unit) {
    val ink = LocalWindowInk.current
    val url = remember(query) { hyprWebUrl(query) }
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = ink.text)
    Row(Modifier.padding(vertical = 10.dp).height(IntrinsicSize.Min)
        .border(1.dp, ink.line, RoundedCornerShape(7.dp)), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            query, { edit(it.take(2048)) },
            Modifier.weight(1f).testTag("window_url").padding(12.dp),
            textStyle = style, singleLine = true, cursorBrush = SolidColor(ink.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { url?.let(done) }),
            decorationBox = { input ->
                Box {
                    if (query.isBlank()) BasicText(stringResource(R.string.hypr_web_hint), style = style.copy(color = ink.muted))
                    input()
                }
            },
        )
        if (url != null) WindowTool(WindowIcon.Check, stringResource(R.string.window_add), "window_url_add") { done(url) }
    }
}
