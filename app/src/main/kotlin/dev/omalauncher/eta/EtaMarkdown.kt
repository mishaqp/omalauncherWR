package dev.omalauncher.eta

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

internal const val ETA_MESSAGE_TEXT_SP = 13
private val etaDefaultMarkdownStyle = TextStyle(fontSize = ETA_MESSAGE_TEXT_SP.sp, lineHeight = (ETA_MESSAGE_TEXT_SP + 6).sp)

@Composable
internal fun EtaMarkdown(text: String, modifier: Modifier = Modifier, bodyStyle: TextStyle = etaDefaultMarkdownStyle) {
    val latest by rememberUpdatedState(text)
    val parsed by produceState("" to emptyList<EtaMd>()) {
        snapshotFlow { latest }.conflate().collect { source ->
            value = source to withContext(Dispatchers.Default) {
                val job = currentCoroutineContext()
                parseEtaMarkdown(source) { job.ensureActive() }
            }
        }
    }
    SelectionContainer(modifier) {
        if (parsed.first.isNotEmpty() && text.startsWith(parsed.first)) {
            MdBlocks(parsed.second, bodyStyle)
        } else {
            BasicText(text, style = bodyStyle.copy(color = etaUi.text))
        }
    }
}

@Composable
private fun MdBlocks(blocks: List<EtaMd>, bodyStyle: TextStyle, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        for (block in blocks) {
            when (block) {
                is EtaMd.Paragraph -> MdText(block.body, style = bodyStyle)
                is EtaMd.Heading -> {
                    val size = when (block.level) { 1 -> 19; 2 -> 17; 3 -> 15; else -> 14 }
                    MdText(block.body, Modifier.padding(top = 2.dp).semantics { heading() },
                        style = TextStyle(fontSize = size.sp, lineHeight = (size + 6).sp), bold = true)
                }
                is EtaMd.Items -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    block.items.forEach { item ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BasicText(item.marker, style = bodyStyle.copy(color = etaUi.secondary))
                            MdBlocks(item.blocks, bodyStyle, Modifier.weight(1f, fill = false))
                        }
                    }
                }
                is EtaMd.Quote -> {
                    val accent = etaUi.accent
                    MdBlocks(block.blocks, bodyStyle, Modifier.fillMaxWidth().drawBehind {
                        val rail = 3.dp.toPx()
                        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - rail else 0f
                        drawRect(accent, topLeft = Offset(x, 0f), size = Size(rail, size.height))
                    }.padding(start = 13.dp))
                }
                is EtaMd.Code -> MdCode(block)
                is EtaMd.Table -> MdTable(block)
                EtaMd.Rule -> Spacer(Modifier.fillMaxWidth().padding(vertical = 3.dp).height(1.dp).background(etaUi.outline))
            }
        }
    }
}

@Composable
private fun MdText(body: EtaRich, modifier: Modifier = Modifier, style: TextStyle = etaDefaultMarkdownStyle, bold: Boolean = false) {
    val colors = etaUi
    val annotated = remember(body, colors) {
        buildAnnotatedString {
            append(body.text)
            for (span in body.marks) {
                val style = when (span.kind) {
                    EtaMdMark.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
                    EtaMdMark.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
                    EtaMdMark.Strike -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                    EtaMdMark.Code -> SpanStyle(fontFamily = FontFamily.Monospace, background = colors.raised)
                    EtaMdMark.Link -> {
                        val linkStyle = SpanStyle(color = colors.accent, textDecoration = TextDecoration.Underline)
                        span.url?.let { addLink(LinkAnnotation.Url(it, TextLinkStyles(style = linkStyle)), span.start, span.end) }
                        continue
                    }
                }
                addStyle(style, span.start, span.end)
            }
        }
    }
    BasicText(annotated, modifier, style = style.copy(color = colors.text,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal))
}

@Composable
private fun MdCode(block: EtaMd.Code) {
    val context = LocalContext.current
    val colors = etaUi
    val shape = RoundedCornerShape(8.dp)
    val copy = stringResource(R.string.files_copy)
    val wrap = stringResource(R.string.eta_chat_code_wrap)
    var wrapsLines by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.outline, shape)) {
        DisableSelection {
            Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (block.language.isEmpty()) Spacer(Modifier.weight(1f))
                else EtaText(block.language, Modifier.weight(1f).padding(start = 3.dp), color = colors.secondary, size = 11, maxLines = 1)
                Row(
                    Modifier.toggleable(wrapsLines, role = Role.Checkbox) { wrapsLines = it }
                        .heightIn(min = 32.dp).padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (wrapsLines) EtaMark(EtaIcon.Check, colors.accent, Modifier.size(11.dp))
                    EtaText(wrap, size = 11, color = if (wrapsLines) colors.accent else colors.secondary, maxLines = 1)
                }
                Box(Modifier.clickable(role = Role.Button) {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(copy, block.text))
                }.heightIn(min = 32.dp).padding(horizontal = 6.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
                    EtaText(copy, size = 11, color = colors.accent, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.outline))
        val overflow = if (wrapsLines) Modifier else Modifier.horizontalScroll(scroll)
        BasicText(block.text, Modifier.fillMaxWidth().then(overflow).padding(horizontal = 8.dp, vertical = 6.dp),
            softWrap = wrapsLines, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                lineHeight = 17.sp, color = colors.text))
    }
}

@Composable
private fun MdTable(block: EtaMd.Table) {
    val colors = etaUi
    val shape = RoundedCornerShape(10.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(shape).border(1.dp, colors.outline, shape)) {
        val width = (maxWidth / block.rows.first().size).coerceAtLeast(108.dp)
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            block.rows.forEachIndexed { index, cells ->
                if (index > 0) Spacer(Modifier.width(width * cells.size).height(1.dp).background(colors.outline))
                Row(Modifier.background(if (index == 0) colors.raised else colors.surface)) {
                    cells.forEach { body ->
                        MdText(body, Modifier.width(width).padding(horizontal = 8.dp, vertical = 6.dp), bold = index == 0)
                    }
                }
            }
        }
    }
}
