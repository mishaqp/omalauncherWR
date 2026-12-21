package dev.omalauncher.eta

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.files.lineStarts
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun EtaWorkshopEditor(
    project: EtaWorkshopProject, busy: Boolean,
    checkCode: (EtaWorkshopProject, String) -> EtaWorkshopChecked, saveCode: (String) -> Unit,
    modifier: Modifier = Modifier, onDirty: (Boolean) -> Unit = {},
) = key(project.id, project.source) {
    val colors = etaUi
    val focus = LocalFocusManager.current
    val requestFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val field = rememberSaveable(saver = listSaver<TextFieldState, Any?>(
        save = { listOf(it.text.toString().takeUnless(project.source::equals), it.selection.start, it.selection.end) },
        restore = { TextFieldState(it[0] as? String ?: project.source, TextRange(it[1] as Int, it[2] as Int)) },
    )) { TextFieldState(project.source, TextRange.Zero) }
    val source = field.text.toString()
    val dirty = source.trim() != project.source
    val notifyDirty by rememberUpdatedState(onDirty)
    LaunchedEffect(dirty) { notifyDirty(dirty) }
    val starts = remember(source) { lineStarts(source) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var limit by remember { mutableStateOf(false) }
    var confirming by remember(source) { mutableStateOf(false) }
    LaunchedEffect(limit) {
        if (limit) {
            delay(3500)
            limit = false
        }
    }
    val saved by key(project.assets) {
        produceState<EtaWorkshopReview?>(null) {
            value = etaWorkshopEditorReview(project, project.source, checkCode)
        }
    }
    val review = if (project.source == source) saved else key(source, project.assets) {
        val edited by produceState<EtaWorkshopReview?>(null) {
            value = etaWorkshopEditorReview(project, source, checkCode)
        }
        edited
    }
    val checked = review?.checked
    val warning = remember(saved, checked) { etaWorkshopEditorWarning(saved?.checked, checked) }
    val save = stringResource(R.string.eta_workshop_editor_save)
    val placeholder = stringResource(R.string.eta_workshop_editor_empty)
    var searching by rememberSaveable { mutableStateOf(false) }
    var live by rememberSaveable { mutableStateOf(false) }
    val canSave = !busy && !limit && checked != null && checked.source != project.source && (project.source.isBlank() || saved != null)
    val status = when {
        limit || source.isBlank() -> stringResource(R.string.eta_workshop_editor_limit, ETA_WORKSHOP_SOURCE_LIMIT / 1024)
        warning != null -> warning
        review == null -> stringResource(R.string.settings_checking)
        checked != null -> stringResource(R.string.eta_workshop_checked, checked.program.level)
        else -> review.message?.takeIf { it.isNotBlank() } ?: stringResource(R.string.eta_review_invalid)
    }
    val problem = limit || warning != null || review != null && checked == null
    val errorAt = review?.offset?.takeUnless { limit }
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 12.dp).padding(bottom = 8.dp)) {
        val compact = maxHeight < 210.dp
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!compact) EtaWorkshopEditorBar(field, starts, dirty, busy, live, { searching = true }) { live = !live }
            if (live && !compact) {
                val area = Modifier.fillMaxWidth().weight(.75f).clip(EtaShapes.control).background(colors.surface)
                if (checked != null) EtaWorkshopDraftPreview(project.fileName, checked, area)
                else Box(area, contentAlignment = Alignment.Center) {
                    EtaText(stringResource(if (review == null && source.isNotBlank()) R.string.settings_checking else R.string.eta_review_invalid),
                        color = colors.secondary, size = 13)
                }
            }
            LeftToRight {
                Row(Modifier.fillMaxWidth().weight(1f).clip(EtaShapes.control).background(colors.surface)
                    .border(.75.dp, colors.outline, EtaShapes.control).padding(vertical = 10.dp).padding(end = 9.dp)) {
                    EtaWorkshopNumbers(starts, field, { layout }, scroll, errorAt)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        if (source.isEmpty()) EtaText(placeholder, size = 14, color = colors.secondary)
                        BasicTextField(
                            state = field, readOnly = busy,
                            modifier = Modifier.fillMaxSize().focusRequester(requestFocus).semantics { contentDescription = placeholder },
                            textStyle = TextStyle(color = colors.text, fontSize = 14.sp, lineHeight = 21.sp,
                                fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            cursorBrush = SolidColor(colors.accent), scrollState = scroll,
                            onTextLayout = { layout = it() },
                            inputTransformation = remember {
                                InputTransformation {
                                    limit = !etaWorkshopInputFits(asCharSequence())
                                    if (limit) revertAllChanges()
                                }
                            },
                            outputTransformation = remember(colors, errorAt) { etaWorkshopHighlight(colors, errorAt) },
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val ink = if (problem) colors.danger else colors.secondary
                Row(Modifier.weight(1f).heightIn(min = 46.dp).clip(EtaShapes.row).semantics { liveRegion = LiveRegionMode.Polite }
                    .clickable(enabled = errorAt != null) {
                        val offset = errorAt ?: return@clickable
                        field.edit { selection = TextRange(offset) }
                        requestFocus.requestFocus()
                        val lines = layout ?: return@clickable
                        val top = lines.getLineTop(lines.getLineForOffset(offset.coerceAtMost(lines.layoutInput.text.length)))
                        scope.launch { scroll.animateScrollTo((top - scroll.viewportSize / 3).toInt().coerceIn(0, scroll.maxValue)) }
                    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (problem || checked != null) EtaMark(if (problem) EtaIcon.Alert else EtaIcon.Check, ink, Modifier.size(16.dp))
                    key(status) {
                        EtaText(status, Modifier.heightIn(max = if (compact) 40.dp else 70.dp).verticalScroll(rememberScrollState()),
                            color = ink, size = 12)
                    }
                }
                if (compact) EtaIconButton(EtaIcon.Search, stringResource(R.string.editor_find)) { searching = true }
                EtaPill(save, enabled = canSave, primary = true, modifier = Modifier.widthIn(max = 155.dp)) {
                    focus.clearFocus()
                    confirming = true
                }
            }
        }
    }
    if (searching) EtaWorkshopSearch(source, field.selection, busy, edit = { next, range ->
        if (!busy && field.text.toString() == source && etaWorkshopInputFits(next)) {
            field.edit {
                replace(0, length, next)
                selection = range
            }
        }
    }) { match ->
        searching = false
        if (match != null && match.max <= field.text.length) {
            field.edit { selection = match }
            scope.launch {
                val lines = layout ?: return@launch
                val top = lines.getLineTop(lines.getLineForOffset(match.start.coerceAtMost(lines.layoutInput.text.length)))
                scroll.scrollTo((top - scroll.viewportSize / 3).toInt().coerceIn(0, scroll.maxValue))
            }
        }
    }
    if (confirming && canSave) {
        EtaWorkshopEditorConfirm(project.source, checked.source, save, warning, onClose = { confirming = false }) {
            confirming = false
            saveCode(checked.source)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EtaWorkshopEditorBar(
    field: TextFieldState, starts: IntArray, dirty: Boolean, busy: Boolean, live: Boolean, search: () -> Unit, toggle: () -> Unit,
) {
    val colors = etaUi
    val cursor = field.selection.end
    val line = starts.lineAt(cursor)
    val position = "${line + 1}:${cursor - starts[line] + 1}"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        EtaMark(EtaIcon.File, colors.secondary, Modifier.size(16.dp))
        val label = if (dirty) stringResource(R.string.editor_title_unsaved, position) else position
        EtaText(label, Modifier.weight(1f).padding(start = 7.dp), size = 13, color = colors.secondary, maxLines = 1)
        EtaIconButton(EtaIcon.Search, stringResource(R.string.editor_find), onClick = search)
        EtaIconButton(EtaIcon.Frame, stringResource(R.string.eta_review_preview_note), primary = live, onClick = toggle)
        EditorHistoryKey("↶", stringResource(R.string.editor_key_undo), !busy && field.undoState.canUndo) { field.undoState.undo() }
        EditorHistoryKey("↷", stringResource(R.string.editor_key_redo), !busy && field.undoState.canRedo) { field.undoState.redo() }
    }
}

@Composable
private fun EditorHistoryKey(glyph: String, description: String, enabled: Boolean, action: () -> Unit) {
    Box(Modifier.size(44.dp).clip(EtaShapes.row).semantics { contentDescription = description }
        .clickable(enabled = enabled, role = Role.Button, onClick = action), contentAlignment = Alignment.Center) {
        EtaText(glyph, color = if (enabled) etaUi.text else etaUi.secondary.copy(alpha = .5f), size = 22)
    }
}

private fun IntArray.lineAt(offset: Int) = binarySearch(offset).let { if (it >= 0) it else -it - 2 }.coerceAtLeast(0)

@Composable
private fun EtaWorkshopNumbers(
    starts: IntArray, field: TextFieldState, layout: () -> TextLayoutResult?, scroll: ScrollState, errorAt: Int?,
) {
    val colors = etaUi
    val measure = rememberTextMeasurer(cacheSize = 96)
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 21.sp, color = colors.secondary)
    val digits = starts.size.toString().length.coerceAtLeast(2)
    val width = with(LocalDensity.current) { measure.measure("0".repeat(digits), style).size.width.toDp() + 19.dp }
    Canvas(Modifier.fillMaxHeight().width(width).clipToBounds()) {
        val result = layout() ?: return@Canvas
        val top = scroll.value.toFloat()
        val first = result.getLineStart(result.getLineForVerticalPosition(top))
        val cursor = starts.lineAt(field.selection.end)
        val problem = errorAt?.let(starts::lineAt)
        for (i in starts.lineAt(first) until starts.size) {
            if (starts[i] > result.layoutInput.text.length) break
            val y = result.getLineTop(result.getLineForOffset(starts[i])) - top
            if (y > size.height) break
            val ink = when (i) {
                problem -> colors.danger
                cursor -> colors.text
                else -> colors.secondary.copy(alpha = .76f)
            }
            val label = measure.measure((i + 1).toString(), style.copy(color = ink))
            drawText(label, topLeft = Offset(size.width - label.size.width - 10.dp.toPx(), y))
        }
    }
}

private fun etaWorkshopHighlight(colors: EtaUiColors, errorAt: Int?): OutputTransformation {
    fun tint(dark: Long, light: Long) = when {
        colors.monochrome -> colors.text
        colors.surface.luminance() < .4f -> Color(dark)
        else -> Color(light)
    }
    val palette = mapOf(
        EtaWorkshopInk.Comment to SpanStyle(colors.secondary, fontStyle = FontStyle.Italic),
        EtaWorkshopInk.Keyword to SpanStyle(tint(0xffcbb3fc, 0xff7432a2), fontWeight = FontWeight.Bold),
        EtaWorkshopInk.Node to SpanStyle(tint(0xff98cbff, 0xff1d5698), fontWeight = FontWeight.SemiBold),
        EtaWorkshopInk.Number to SpanStyle(tint(0xffffc98c, 0xff894407)),
        EtaWorkshopInk.Text to SpanStyle(tint(0xff99dbaf, 0xff1a693f)),
        EtaWorkshopInk.Property to SpanStyle(tint(0xff93dadd, 0xff1d626b)),
    )
    return OutputTransformation {
        for (span in etaWorkshopSyntax(toString())) addStyle(palette.getValue(span.ink), span.start, span.end)
        if (errorAt != null && length > 0) {
            val at = errorAt.coerceIn(0, length - 1)
            addStyle(SpanStyle(colors.danger, textDecoration = TextDecoration.Underline), at, at + 1)
        }
    }
}
