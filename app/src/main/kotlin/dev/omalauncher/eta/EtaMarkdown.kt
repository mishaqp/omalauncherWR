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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.omalauncher.R
import dev.omalauncher.ui.home.PromptBarSettings
import dev.omalauncher.ui.home.PromptBarSample
import dev.omalauncher.ui.home.PromptBarStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

internal const val ETA_MESSAGE_TEXT_SP = 15
private val etaDefaultMarkdownStyle = TextStyle(fontSize = ETA_MESSAGE_TEXT_SP.sp, lineHeight = (ETA_MESSAGE_TEXT_SP + 6).sp)

@Composable
internal fun EtaMarkdown(
    text: String, modifier: Modifier = Modifier, bodyStyle: TextStyle = etaDefaultMarkdownStyle,
    promptBar: PromptBarSettings? = null, evidence: List<EtaAnswerSource>? = null, onHeading: ((LayoutCoordinates) -> Unit)? = null,
) {
    val latest by rememberUpdatedState(text)
    val parsed by produceState("" to emptyList<EtaMd>()) {
        snapshotFlow { latest }.conflate().collect { source ->
            value = source to withContext(Dispatchers.Default) {
                val job = currentCoroutineContext()
                parseEtaMarkdown(source) { job.ensureActive() }
            }
            delay(if (source.length < 4096) 40L else 85L)
        }
    }
    val headings = remember(parsed, onHeading != null) {
        if (onHeading == null) emptyList() else etaAnswerHeadings(parsed.second, parsed.first.length)
    }
    val showOutline = headings.isNotEmpty() && parsed.first == text
    val anchors = remember(headings) { mutableMapOf<Int, LayoutCoordinates>() }
    var outline by remember(headings) { mutableStateOf(false) }
    if (showOutline) {
        val title = stringResource(R.string.eta_branch76_contents)
        EtaPill(title + " · " + headings.size, icon = EtaIcon.Menu,
            modifier = Modifier.padding(bottom = 6.dp).testTag("eta_answer_outline")) { outline = true }
        if (outline) EtaMobileSheet(title, { outline = false }, secure = true) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                itemsIndexed(headings, key = { _, section -> section.index }) { number, section ->
                    Row(Modifier.fillMaxWidth().clip(EtaShapes.row).testTag("eta_answer_section_$number")
                        .clickable(role = Role.Button) {
                            anchors[section.index]?.let { onHeading?.invoke(it) }
                            outline = false
                        }.heightIn(min = 48.dp).padding(start = (10 + 9 * (section.value.level - 1)).dp,
                            end = 10.dp, top = 7.dp, bottom = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        EtaText((number + 1).toString(), size = 13, color = etaUi.secondary)
                        EtaText(section.value.body.text, Modifier.weight(1f), strong = section.value.level < 3, maxLines = 3)
                    }
                }
            }
        }
    }
    SelectionContainer(modifier) {
        if (parsed.first.isNotEmpty() && text.startsWith(parsed.first)) {
            MdBlocks(parsed.second, bodyStyle, anchors = anchors.takeIf { showOutline },
                promptBar = promptBar.takeIf { parsed.first == text })
        } else {
            BasicText(text, style = bodyStyle.copy(color = etaUi.text))
        }
    }
    if (showOutline && text.length >= 1200) {
        EtaPill(stringResource(R.string.eta_branch76_contents), icon = EtaIcon.Menu,
            modifier = Modifier.padding(top = 6.dp).testTag("eta_answer_outline_bottom")) { outline = true }
    }
    if (evidence != null && parsed.first == text) EtaAnswerReferences(evidence, parsed.second)
}

@Composable
private fun MdBlocks(blocks: List<EtaMd>, bodyStyle: TextStyle, modifier: Modifier = Modifier,
    anchors: MutableMap<Int, LayoutCoordinates>? = null, promptBar: PromptBarSettings? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(11.dp)) {
        for ((index, block) in blocks.withIndex()) {
            when (block) {
                is EtaMd.Paragraph -> MdText(block.body, style = bodyStyle)
                is EtaMd.Heading -> {
                    val size = when (block.level) { 1 -> 21; 2 -> 19; 3 -> 17; else -> 16 }
                    val target = if (anchors == null) Modifier else Modifier.onPlaced { anchors[index] = it }
                    MdText(block.body, target.padding(top = 4.dp).semantics { heading() },
                        style = TextStyle(fontSize = size.sp, lineHeight = (size + 6).sp), bold = true)
                }
                is EtaMd.Items -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    block.items.forEach { item ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BasicText(item.marker, style = bodyStyle.copy(color = etaUi.secondary))
                            MdBlocks(item.blocks, bodyStyle, Modifier.weight(1f, fill = false))
                        }
                    }
                }
                is EtaMd.Quote -> {
                    val accent = etaUi.secondary
                    MdBlocks(block.blocks, bodyStyle, Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(etaUi.surface).drawBehind {
                        val rail = 2.dp.toPx()
                        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - rail else 0f
                        drawRect(accent, topLeft = Offset(x, 0f), size = Size(rail, size.height))
                    }.padding(horizontal = 13.dp, vertical = 9.dp))
                }
                is EtaMd.Code -> if (block.language == "oml-bar" && promptBar != null) {
                    DisableSelection { EtaBarProposal(block, promptBar) }
                } else MdCode(block)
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
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal))
}

@Composable
private fun EtaBarProposal(block: EtaMd.Code, settings: PromptBarSettings) {
    val style = remember(block.text) { PromptBarStyle.parse(block.text) }
    if (style == null) {
        EtaText(stringResource(R.string.prompt_bar_invalid), color = etaUi.secondary, size = 13)
        MdCode(block)
        return
    }
    if (!settings.enabled) {
        EtaText(stringResource(R.string.prompt_bar_hidden), color = etaUi.secondary, size = 13)
        return
    }
    PromptBarSample(style)
    val applied = settings.custom?.source == style.source
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        EtaPill(stringResource(if (applied) R.string.prompt_bar_applied else R.string.prompt_bar_apply),
            primary = !applied, enabled = !applied, icon = EtaIcon.Check,
            modifier = Modifier.weight(1f).testTag("eta_apply_prompt_bar")) {
            settings.applyStyle(style)
        }
    }
    var details by remember(block.text) { mutableStateOf(false) }
    EtaPill(stringResource(if (details) R.string.eta_result_less else R.string.eta_result_details),
        icon = if (details) EtaIcon.Collapse else EtaIcon.Expand) { details = !details }
    if (details) MdCode(block)
}

@Composable
private fun MdCode(block: EtaMd.Code) {
    val context = LocalContext.current
    val colors = etaUi
    val shape = RoundedCornerShape(14.dp)
    val copy = stringResource(R.string.files_copy)
    val wrap = stringResource(R.string.eta_chat_code_wrap)
    val longLine = remember(block.text) { block.text.length > 2800 && block.text.lineSequence().any { it.length > 2800 } }
    var wrapsLines by rememberSaveable { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    if (copied) LaunchedEffect(Unit) { delay(1300L); copied = false }
    val scroll = rememberScrollState()
    val syntax = remember(block, colors) {
        buildAnnotatedString {
            append(block.text)
            for (span in block.spans) {
                val style = when (span.kind) {
                    EtaCodeKind.Comment -> SpanStyle(color = colors.secondary, fontStyle = FontStyle.Italic)
                    EtaCodeKind.Keyword -> SpanStyle(color = colors.accent, fontWeight = FontWeight.Bold)
                    EtaCodeKind.StringValue -> SpanStyle(color = colors.success)
                    EtaCodeKind.Key -> SpanStyle(color = colors.accent)
                    EtaCodeKind.Literal -> SpanStyle(color = colors.success, fontWeight = FontWeight.SemiBold)
                    EtaCodeKind.Function -> SpanStyle(fontWeight = FontWeight.SemiBold)
                }
                addStyle(style, span.start, span.end)
            }
        }
    }
    var expanded by remember(block) { mutableStateOf(false) }
    @Composable
    fun Toolbar(fullscreen: Boolean, wrapped: Boolean, setWrap: (Boolean) -> Unit) {
        DisableSelection {
            BoxWithConstraints(Modifier.fillMaxWidth().background(colors.raised.copy(alpha = .65f))) {
                val compact = maxWidth.value < 310f * LocalDensity.current.fontScale
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (block.language.isEmpty()) Spacer(Modifier.weight(1f))
                    else EtaText(block.language, Modifier.weight(1f).padding(start = 8.dp), color = colors.secondary,
                        size = 12, maxLines = 1)
                    if (!longLine) Row(
                        Modifier.testTag(if (fullscreen) "eta_code_wrap" else "eta_md_wrap").clip(RoundedCornerShape(9.dp))
                            .semantics { if (compact) contentDescription = wrap }
                            .toggleable(wrapped, role = Role.Checkbox) { setWrap(it) }
                            .heightIn(min = 42.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (wrapped) EtaMark(EtaIcon.Check, colors.accent, Modifier.size(13.dp))
                        if (!compact || !wrapped) EtaText(if (compact) "↩" else wrap, size = if (compact) 18 else 12,
                            color = if (wrapped) colors.accent else colors.secondary, maxLines = 1)
                    }
                    Box(Modifier.size(42.dp).testTag(if (fullscreen) "eta_code_copy" else "eta_md_copy").clip(RoundedCornerShape(9.dp))
                        .semantics { contentDescription = copy }
                        .clickable(role = Role.Button, onClickLabel = copy) {
                            context.getSystemService(ClipboardManager::class.java)?.let { clipboard ->
                                clipboard.setPrimaryClip(ClipData.newPlainText(copy, block.text))
                                copied = true
                            }
                        }, contentAlignment = Alignment.Center) {
                        EtaMark(if (copied) EtaIcon.Check else EtaIcon.Copy, colors.text, Modifier.size(16.dp))
                    }
                    val action = stringResource(if (fullscreen) R.string.eta_ws_dismiss else R.string.eta_branch76_code)
                    Box(Modifier.size(44.dp).testTag(if (fullscreen) "eta_code_close" else "eta_md_fullscreen")
                        .clip(RoundedCornerShape(9.dp)).semantics { contentDescription = action }
                        .clickable(role = Role.Button) { expanded = !fullscreen }, contentAlignment = Alignment.Center) {
                        EtaMark(if (fullscreen) EtaIcon.Close else EtaIcon.Fullscreen, colors.text, Modifier.size(18.dp))
                    }
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().testTag("eta_md_code").clip(shape).background(colors.surface)
        .border(.5.dp, colors.outline.copy(alpha = .8f), shape)) {
        Toolbar(false, wrapsLines) { wrapsLines = it }
        Spacer(Modifier.fillMaxWidth().height(.5.dp).background(colors.outline))
        val overflow = if (wrapsLines || longLine) Modifier else Modifier.horizontalScroll(scroll)
        BasicText(syntax, Modifier.fillMaxWidth().then(overflow).padding(12.dp),
            softWrap = wrapsLines || longLine, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                lineHeight = 19.sp, color = colors.text))
    }
    if (expanded) Dialog(onDismissRequest = { expanded = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            securePolicy = SecureFlagPolicy.SecureOn)) {
        var wrapCode by rememberSaveable { mutableStateOf(wrapsLines || longLine) }
        Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().testTag("eta_code_viewer")) {
            Toolbar(true, wrapCode) { wrapCode = it }
            EtaCodeDirection {
                val overflow = if (wrapCode) Modifier else Modifier.horizontalScroll(rememberScrollState())
                SelectionContainer(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    BasicText(syntax, Modifier.fillMaxWidth().then(overflow).padding(16.dp),
                        softWrap = wrapCode, style = TextStyle(fontFamily = FontFamily.Monospace,
                            fontSize = 15.sp, lineHeight = 22.sp, color = colors.text))
                }
            }
        }
    }
}

@Composable
private fun MdTable(block: EtaMd.Table) {
    val colors = etaUi
    val shape = RoundedCornerShape(13.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(shape).border(.5.dp, colors.outline, shape)) {
        val width = (maxWidth / block.rows.first().size).coerceAtLeast(106.dp * LocalDensity.current.fontScale)
        Column(Modifier.testTag("eta_md_table").horizontalScroll(rememberScrollState())) {
            block.rows.forEachIndexed { index, cells ->
                if (index > 0) Spacer(Modifier.width(width * cells.size).height(.5.dp).background(colors.outline))
                Row(Modifier.background(if (index == 0) colors.raised else colors.surface)) {
                    cells.forEachIndexed { column, body ->
                        val align = when (block.alignments.getOrNull(column)) {
                            EtaColumn.Right -> TextAlign.Right
                            EtaColumn.Left -> TextAlign.Left
                            EtaColumn.Center -> TextAlign.Center
                            else -> TextAlign.Start
                        }
                        MdText(body, Modifier.width(width).padding(horizontal = 11.dp, vertical = 10.dp),
                            style = TextStyle(textAlign = align, fontSize = 14.sp, lineHeight = 19.sp), bold = index == 0)
                    }
                }
            }
        }
    }
}
