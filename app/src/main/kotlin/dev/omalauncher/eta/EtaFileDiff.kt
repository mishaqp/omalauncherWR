package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import dev.omalauncher.R

internal class EtaFileDiff(val rows: List<EtaChangeRow>) {
    val added = rows.count { it.edit == EtaLineEdit.Added }
    val removed = rows.count { it.edit == EtaLineEdit.Removed }
    val gaps = rows.indices.filter { rows[it].edit == EtaLineEdit.Gap }
    val digits = (rows.size + gaps.sumOf { rows[it].hidden.size }).toString().length
    val expanded = mutableStateListOf<Int>()
}

internal fun LazyListScope.etaDiffRows(diff: EtaFileDiff?, summary: Boolean = true) {
    if (diff == null || diff.rows.isEmpty()) {
        item {
            EtaText(stringResource(if (diff == null) R.string.settings_checking else R.string.eta_workshop_editor_unchanged),
                Modifier.padding(vertical = 8.dp), color = etaUi.secondary, size = 14)
        }
        return
    }
    if (summary) item {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("eta_diff_counts"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val before = stringResource(R.string.eta_chat_capture_before)
            val after = stringResource(R.string.eta_chat_capture_after)
            EtaText("−${diff.removed}  $before", Modifier.weight(1f), size = 13, strong = true, color = etaUi.danger)
            EtaText("+${diff.added}  $after", Modifier.weight(1f), size = 13, strong = true, color = etaUi.success)
        }
    }
    var start = 0
    for (index in diff.gaps) {
        items(diff.rows.subList(start, index)) { EtaProjectDiffLine(it, diff.digits) }
        val gap = diff.rows[index].hidden
        val expanded = index in diff.expanded
        item {
            EtaDiffGap(gap.size, expanded) {
                if (expanded) diff.expanded.remove(index) else diff.expanded.add(index)
            }
        }
        if (expanded) items(gap) { EtaProjectDiffLine(it, diff.digits) }
        start = index + 1
    }
    items(diff.rows.subList(start, diff.rows.size)) { EtaProjectDiffLine(it, diff.digits) }
}

@Composable
private fun EtaDiffGap(count: Int, expanded: Boolean, toggle: () -> Unit) {
    val label = stringResource(if (expanded) R.string.eta_diff_hide_context else R.string.eta_diff_show_context, count)
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).background(etaUi.raised)
        .testTag("eta_diff_context")
        .semantics { if (expanded) collapse { toggle(); true } else expand { toggle(); true } }
        .clickable(role = Role.Button, onClickLabel = label, onClick = toggle)
        .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        EtaMark(if (expanded) EtaIcon.Collapse else EtaIcon.Expand, etaUi.accent, Modifier.size(16.dp))
        EtaText(label, size = 13, color = etaUi.accent)
    }
}

@Composable
internal fun EtaProjectDiffLine(row: EtaChangeRow, digits: Int = 2) {
    val colors = etaUi
    val ink = when (row.edit) {
        EtaLineEdit.Added -> colors.success
        EtaLineEdit.Removed -> colors.danger
        EtaLineEdit.Same, EtaLineEdit.Gap -> colors.secondary
    }
    val marker = when (row.edit) {
        EtaLineEdit.Added -> "+"
        EtaLineEdit.Removed -> "−"
        else -> " "
    }
    val surface = if (row.edit == EtaLineEdit.Same) colors.background else ink.copy(alpha = .1f)
    val before = row.beforeLine?.toString().orEmpty().padStart(digits)
    val after = row.afterLine?.toString().orEmpty().padStart(digits)
    val style = TextStyle(fontFamily = FontFamily.Monospace, color = colors.text, fontSize = 13.sp, lineHeight = 19.sp)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().background(surface).padding(horizontal = 6.dp, vertical = 2.dp)) {
            BasicText("$before $after $marker ", style = style.copy(color = ink, fontSize = 11.sp))
            val text = buildAnnotatedString {
                append(row.text)
                row.highlight?.let { addStyle(SpanStyle(background = ink.copy(alpha = .26f),
                    fontWeight = FontWeight.Bold), it.first, it.last + 1) }
                row.ending?.let { end ->
                    pushStyle(SpanStyle(color = ink, fontWeight = FontWeight.Bold))
                    append(when (end) {
                        "\r\n" -> " ␍␊"
                        "\r" -> " ␍"
                        "\n" -> " ␊"
                        else -> " ∅"
                    })
                    pop()
                }
            }
            SelectionContainer(Modifier.weight(1f)) {
                BasicText(text, style = style)
            }
        }
    }
}
