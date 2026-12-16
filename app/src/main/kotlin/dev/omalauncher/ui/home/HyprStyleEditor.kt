package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.keyStepped
import dev.omalauncher.widgets.*
import kotlin.math.roundToInt

private const val PRESETS = "hyprland.presets"
private val editSaver = listSaver<HyprEdit, String>(
    save = { it.draft.save() },
    restore = { HyprEdit(HyprDraft.restore(it)) },
)
internal val hyprLabel = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Color(0xffe6edf2))
internal val faintInk = Color(0xffa4afbe)
internal val editorLine = Color(0xff363d48)
private val LocalEditor = staticCompositionLocalOf<HyprEdit?> { null }

private enum class Section(@StringRes val title: Int, val path: String) {
    Style(R.string.hypr_editor_themes, "M12 3a9 9 0 1 0 0 18h1a2 2 0 0 0 1-3.7A1.8 1.8 0 0 1 15 14h3q3 0 3-3c0-4-4-8-9-8ZM7 12h.5M10 8h.5M15 8.5h.5"),
    Windows(R.string.windows_name, "M3 4H21V20H3ZM3 9H21M6 6.5H7"),
    Bar(R.string.hypr_editor_bar, "M3 4H21V10H3ZM3 14V20H21V14M6 7H8M16 7H18"),
    Layout(R.string.hypr_editor_layout, WindowIcon.Grid.path),
    Motion(R.string.hypr_motion_title, "M3 13H7L11 4L15 20L18 11H21"),
}

@Composable
internal fun HyprStyleEditor(scene: HyprLayout, onApply: (HyprLayout) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val storage = remember { LauncherData.prefs(context) }
    val original = remember(scene.id) { HyprPresets.decode(storage.getString(PRESETS, null).orEmpty()) }
    val edit = rememberSaveable(scene.id, saver = editSaver) { HyprEdit(HyprDraft(scene, original)) }
    var tab by rememberSaveable { mutableStateOf(Section.Style) }
    var sample by remember { mutableStateOf<MotionEffect?>(null) }
    var replay by remember { mutableIntStateOf(0) }
    val shape = RoundedCornerShape(15.dp)
    val page = edit.draft.scene
    val style = page.style
    val color = Color(style.accent).takeIf { it.luminance() > .25f } ?: Color(0xffe6edf2)
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalEditor provides edit) {
            LauncherDirection {
                BoxWithConstraints(
                    Modifier.imePadding().padding(10.dp).widthIn(max = 440.dp).fillMaxWidth().clip(shape)
                        .background(Color(0xff14171d)).border(1.dp, editorLine, shape)
                        .testTag("hypr_appearance").padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    val short = maxHeight < 540.dp
                    val pin = maxHeight >= 428.dp
                    val preview: @Composable () -> Unit = {
                        if (tab == Section.Motion) MotionPreview(style, sample, replay, short) {
                            sample = sample?.takeIf(style.motion::enabled)
                            replay++
                        } else HyprPreview(page, short)
                    }
                    Column {
                        EditorTabs(tab, color) { tab = it }
                        if (pin) preview()
                        key(tab) {
                            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                                if (!pin) preview()
                                when (tab) {
                                    Section.Style -> ThemeControls(edit, color)
                                    Section.Windows -> WindowControls(style, color, edit::style)
                                    Section.Bar -> BarControls(style.bar, color) { edit.style(style.copy(bar = it)) }
                                    Section.Layout -> LayoutControls(edit, color)
                                    Section.Motion -> MotionControls(style.motion, color) { next, effect ->
                                        edit.style(style.copy(motion = next))
                                        sample = effect
                                        replay++
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        Spacer(Modifier.fillMaxWidth().height(1.dp).background(editorLine))
                        Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            EditorIcon(R.string.editor_key_undo, "M9 5L3 11L9 17M3 11H14Q21 11 21 19",
                                "hypr_undo", edit.canUndo, edit::undo)
                            val reset = if (tab == Section.Motion) "hypr_motion_reset" else "hypr_reset"
                            EditorIcon(R.string.style_reset, WindowIcon.Reset.path, reset, true) {
                                when (tab) {
                                    Section.Style -> {
                                        val defaults = HyprStyle()
                                        edit.style(style.copy(accent = defaults.accent, inactive = defaults.inactive, background = defaults.background))
                                    }
                                    Section.Windows -> edit.style(HyprStyle(
                                        accent = style.accent, background = style.background, inactive = style.inactive,
                                        bar = style.bar, motion = style.motion,
                                    ))
                                    Section.Bar -> edit.style(style.copy(bar = HyprBar()))
                                    Section.Layout -> edit.layout(page.copy(mode = TileMode.Master, primary = .49f, secondary = .51f, splits = emptyList(), zoom = null, docking = ""))
                                    Section.Motion -> {
                                        edit.style(style.copy(motion = HyprMotion()))
                                        sample = null
                                        replay++
                                    }
                                }
                            }
                            StyleAction(R.string.files_cancel, Modifier.weight(1f).testTag("hypr_cancel"), action = close)
                            StyleAction(R.string.editor_save, Modifier.weight(1.14f).testTag("hypr_save"), color) {
                                val library = edit.draft.presets
                                if (library != original) storage.edit().putString(PRESETS, library.encode()).apply()
                                onApply(edit.draft.scene)
                                close()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorTabs(tab: Section, accent: Color, select: (Section) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup().padding(bottom = 10.dp)) {
        for (page in Section.entries) {
            val current = page == tab
            val label = stringResource(page.title)
            val color = if (current) accent else faintInk
            val size = if (current) Modifier.weight(1f) else Modifier.width(42.dp)
            Column(
                size.testTag("hypr_tab_$page").semantics { contentDescription = label }
                    .selectable(current, role = Role.Tab) { select(page) },
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = 45.dp), Arrangement.Center, Alignment.CenterVertically) {
                    EditorGlyph(page.path, color)
                    if (current) BasicText(label, Modifier.padding(start = 7.dp).weight(1f, fill = false),
                        style = hyprLabel.copy(color = color, fontWeight = FontWeight.Medium),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.fillMaxWidth().height(2.dp).background(if (current) accent else editorLine))
            }
        }
    }
}

@Composable
private fun EditorGlyph(path: String, color: Color) {
    val parsed = remember(path) { PathParser().parsePathString(path).toPath(Path()) }
    Canvas(Modifier.size(20.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            drawPath(parsed, color, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun EditorIcon(@StringRes title: Int, path: String, tag: String, enabled: Boolean, click: () -> Unit) {
    val label = stringResource(title)
    Box(
        Modifier.size(42.dp, 46.dp).testTag(tag).semantics { contentDescription = label }
            .clip(RoundedCornerShape(8.dp)).clickable(enabled, role = Role.Button, onClick = click),
        contentAlignment = Alignment.Center,
    ) { EditorGlyph(path, if (enabled) hyprLabel.color else Color(0xff535967)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChoiceRow(options: List<String>, selected: Int, accent: Color, tag: String, change: (Int) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEachIndexed { index, text ->
            val current = index == selected
            val shape = RoundedCornerShape(7.dp)
            Box(
                Modifier.testTag(tag + index).selectable(current, role = Role.RadioButton) { change(index) }
                    .padding(vertical = 4.dp).heightIn(min = 36.dp).clip(shape)
                    .background(if (current) accent.copy(alpha = .1f) else Color.Transparent)
                    .border(1.dp, if (current) accent else editorLine, shape)
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) { BasicText(text, style = hyprLabel.copy(color = if (current) accent else hyprLabel.color)) }
        }
    }
}

@Composable
internal fun StyleAction(@StringRes title: Int, modifier: Modifier, accent: Color? = null, action: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(accent ?: Color.Transparent)
            .clickable(role = Role.Button, onClick = action).heightIn(min = 46.dp).padding(horizontal = 5.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            stringResource(title),
            style = hyprLabel.copy(
                color = if (accent != null && accent.luminance() > .2f) Color(0xff0f1218) else hyprLabel.color,
                textAlign = TextAlign.Center, fontWeight = FontWeight.Medium,
            ),
        )
    }
}

@Composable
internal fun StyleSlider(
    @StringRes label: Int,
    value: Int,
    range: IntRange,
    accent: Color,
    modifier: Modifier = Modifier,
    change: (Int) -> Unit,
) {
    val title = stringResource(label)
    val current by rememberUpdatedState(change)
    val edit = LocalEditor.current
    val suffix = when (label) {
        R.string.hypr_opacity, R.string.hypr_motion_intensity, R.string.hypr_editor_primary, R.string.hypr_editor_secondary -> "%"
        R.string.hypr_motion_duration -> " " + stringResource(R.string.hypr_motion_ms)
        else -> " dp"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicText(title, Modifier.weight(1f), style = hyprLabel)
        BasicText("$value$suffix", style = hyprLabel.copy(color = accent, fontSize = 13.sp, fontFamily = FontFamily.Monospace))
    }
    val span = range.last - range.first
    fun update(x: Float, width: Int, inset: Float) {
        val fraction = ((x - inset) / (width - 2f * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)
        current(range.first + (span * fraction).roundToInt())
    }
    LeftToRight {
        Canvas(
            modifier.fillMaxWidth().height(40.dp).semantics {
                contentDescription = title
                progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat(), span - 1)
                setProgress { current(it.roundToInt().coerceIn(range)); true }
            }.keyStepped(vertical = false) { by, _ ->
                current((value + by).coerceIn(range))
                true
            }.pointerInput(range) { detectTapGestures { update(it.x, size.width, 8.dp.toPx()) } }
                .pointerInput(range) {
                    detectHorizontalDragGestures(
                        onDragStart = { edit?.drag(true) },
                        onDragEnd = { edit?.drag(false) },
                        onDragCancel = { edit?.drag(false) },
                    ) { drag, _ ->
                        drag.consume()
                        update(drag.position.x, size.width, 8.dp.toPx())
                    }
                },
        ) {
            val inset = 8.dp.toPx()
            val thumb = Offset(inset + (size.width - 2f * inset) * (value - range.first) / span, center.y)
            val start = Offset(inset, center.y)
            drawLine(Color(0xff454c5a), start, Offset(size.width - inset, center.y), 4.dp.toPx(), StrokeCap.Round)
            drawLine(accent, start, thumb, 4.dp.toPx(), StrokeCap.Round)
            drawCircle(accent, inset, thumb)
        }
    }
}
