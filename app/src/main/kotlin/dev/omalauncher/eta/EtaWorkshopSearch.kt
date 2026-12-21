package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight

internal class EtaWorkshopMatches(private val source: String, private val query: String) {
    val starts = buildList {
        if (query.isEmpty()) return@buildList
        var position = 0
        while (position < source.length) {
            val hit = source.indexOf(query, position)
            if (hit < 0) break
            add(hit)
            position = hit + query.length
        }
    }

    fun step(index: Int, backward: Boolean) = when {
        starts.isEmpty() -> 0
        backward -> if (index == 0) starts.lastIndex else index - 1
        else -> (index + 1) % starts.size
    }

    fun replace(index: Int, text: String, all: Boolean): String? {
        val start = starts.getOrNull(index) ?: return null
        val count = if (all) starts.size else 1
        val bytes = source.toByteArray().size + count.toLong() * (text.toByteArray().size - query.toByteArray().size)
        if (bytes > ETA_WORKSHOP_SOURCE_LIMIT) return null
        return if (all) source.replace(query, text) else source.replaceRange(start, start + query.length, text)
    }
}

@Composable
internal fun EtaWorkshopSearch(
    source: String, selection: TextRange, busy: Boolean, edit: (String, TextRange) -> Unit, close: (TextRange?) -> Unit,
) {
    val colors = etaUi
    var query by rememberSaveable { mutableStateOf(source.substring(selection.min, selection.max).takeUnless { '\n' in it }.orEmpty()) }
    var replacement by rememberSaveable { mutableStateOf("") }
    var cursor by rememberSaveable { mutableIntStateOf(selection.min) }
    var limit by rememberSaveable { mutableStateOf(false) }
    var undo by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val matches = remember(source, query) { EtaWorkshopMatches(source, query) }
    val index = matches.starts.indexOfFirst { it >= cursor }.coerceAtLeast(0)
    val hit = matches.starts.getOrNull(index)
    fun done() = close(hit?.let { TextRange(it, it + query.length) })
    fun replace(all: Boolean) {
        if (busy || hit == null) return
        val next = matches.replace(index, replacement, all)
        limit = next == null
        if (next != null && next != source) {
            undo = source to hit
            cursor = if (all) 0 else hit + replacement.length
            edit(next, TextRange(cursor))
        }
    }
    EtaMobileSheet(stringResource(R.string.editor_find), onClose = ::done) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LeftToRight {
                EtaField(query, { query = it.etaTextPrefix(ETA_WORKSHOP_SOURCE_LIMIT); limit = false },
                    stringResource(R.string.editor_find_hint))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EtaIconButton(EtaIcon.Collapse, stringResource(R.string.editor_previous_match), enabled = hit != null) {
                    cursor = matches.starts[matches.step(index, backward = true)]
                }
                EtaText(if (hit == null) stringResource(R.string.eta_chat_no_matches) else "${index + 1} / ${matches.starts.size}",
                    Modifier.weight(1f), size = 14)
                EtaIconButton(EtaIcon.Expand, stringResource(R.string.editor_next_match), enabled = hit != null) {
                    cursor = matches.starts[matches.step(index, backward = false)]
                }
            }
            if (hit != null) LeftToRight {
                val end = hit + query.length
                val sample = buildAnnotatedString {
                    append(source.substring(maxOf(0, hit - 36), hit).substringAfterLast('\n'))
                    withStyle(SpanStyle(background = colors.accent, color = colors.onAccent)) { append(query) }
                    append(source.substring(end, minOf(source.length, end + 36)).substringBefore('\n'))
                }
                BasicText(sample, style = TextStyle(color = colors.text, fontSize = 14.sp, fontFamily = FontFamily.Monospace), maxLines = 4)
            }
            LeftToRight {
                EtaField(replacement, { replacement = it.etaTextPrefix(ETA_WORKSHOP_SOURCE_LIMIT); limit = false },
                    stringResource(R.string.eta_studio_replace_with), enabled = !busy)
            }
            if (limit) EtaText(stringResource(R.string.eta_workshop_editor_limit, ETA_WORKSHOP_SOURCE_LIMIT / 1024),
                size = 13, color = colors.danger)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EtaPill(stringResource(R.string.style_replace), enabled = !busy && hit != null, modifier = Modifier.weight(1f)) {
                    replace(false)
                }
                EtaPill(stringResource(R.string.eta_studio_replace_all), enabled = !busy && hit != null, modifier = Modifier.weight(1f)) {
                    replace(true)
                }
            }
            undo?.let { (original, offset) ->
                EtaPill(stringResource(R.string.editor_key_undo), enabled = !busy, icon = EtaIcon.Retry) {
                    undo = null
                    limit = false
                    cursor = offset
                    edit(original, TextRange(offset))
                }
            }
        }
        EtaPill(stringResource(R.string.eta_workspace_done), primary = true, modifier = Modifier.fillMaxWidth().padding(12.dp),
            onClick = ::done)
    }
}
