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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R
import dev.omalauncher.theme.Toml
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.keyStepped
import dev.omalauncher.widgets.HyprMotion
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.MotionEffect
import kotlin.math.roundToInt

private val styleSaver = Saver<HyprStyle, String>(
    save = { Toml.write(it.encode()) },
    restore = { HyprStyle.decode(Toml.parse(it)) },
)
internal val hyprLabel = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, color = Color(0xffe6edf2))
private val accents = listOf(0xff5ce4c9, 0xffc2ef85, 0xff82bfff, 0xffbc9bff, 0xffff91ad, 0xffffbf78).map { it.toInt() }
private val surfaces = listOf(0xff12151b, 0xff040506, 0xff1a2522, 0xff141e30, 0xff241c32, 0xff322127).map { it.toInt() }
private val outlines = listOf(0xff424a57, 0xff292f38, 0xff677880, 0xff385f5e, 0xff485c7d, 0xff625172).map { it.toInt() }

@Composable
internal fun HyprStyleEditor(style: HyprStyle, onApply: (HyprStyle) -> Unit, close: () -> Unit) {
    var draft by rememberSaveable(style, stateSaver = styleSaver) { mutableStateOf(style) }
    var motionTab by rememberSaveable { mutableStateOf(false) }
    var sample by remember { mutableStateOf<MotionEffect?>(null) }
    var replay by remember { mutableIntStateOf(0) }
    val shape = RoundedCornerShape(16.dp)
    val color = Color(draft.accent)
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        LauncherDirection {
            BoxWithConstraints(
                Modifier.padding(12.dp).widthIn(max = 410.dp).fillMaxWidth().clip(shape)
                    .background(Color(0xff151820)).border(1.dp, Color(0xff39404e), shape)
                    .testTag("hypr_appearance").padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                val short = maxHeight < 480.dp
                val pin = !short || (motionTab && maxHeight >= 330.dp)
                val preview: @Composable () -> Unit = {
                    if (motionTab) MotionPreview(draft, sample, replay, short) {
                        sample = sample?.takeIf(draft.motion::enabled)
                        replay++
                    } else StylePreview(draft)
                }
                Column {
                    StyleTabs(motionTab, color) { motionTab = it }
                    if (pin) preview()
                    key(motionTab) {
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            if (!pin) preview()
                            if (motionTab) {
                                MotionControls(draft.motion, color) { next, effect ->
                                    draft = draft.copy(motion = next)
                                    sample = effect
                                    replay++
                                }
                                StyleAction(R.string.style_reset, Modifier.fillMaxWidth().testTag("hypr_motion_reset")) {
                                    draft = draft.copy(motion = HyprMotion())
                                    sample = null
                                    replay++
                                }
                            } else {
                                StyleColors(R.string.hypr_accent, draft.accent, accents) { draft = draft.copy(accent = it) }
                                StyleColors(R.string.style_bars_background, draft.background, surfaces) { draft = draft.copy(background = it) }
                                StyleColors(R.string.hypr_inactive, draft.inactive, outlines) { draft = draft.copy(inactive = it) }
                                StyleSlider(R.string.style_border_width, draft.border, HyprStyle.borders, color) { draft = draft.copy(border = it) }
                                StyleSlider(R.string.hypr_radius, draft.radius, HyprStyle.radii, color) { draft = draft.copy(radius = it) }
                                StyleSlider(R.string.hypr_gap, draft.gap, HyprStyle.gaps, color) { draft = draft.copy(gap = it) }
                                StyleSlider(R.string.hypr_opacity, draft.opacity, HyprStyle.opacities, color) { draft = draft.copy(opacity = it) }
                                StyleAction(R.string.style_reset, Modifier.fillMaxWidth().testTag("hypr_reset")) { draft = HyprStyle(motion = draft.motion) }
                            }
                        }
                    }
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(Color(0xff39404e)))
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StyleAction(R.string.files_cancel, Modifier.weight(1f).testTag("hypr_cancel"), action = close)
                        StyleAction(R.string.editor_save, Modifier.weight(1f).testTag("hypr_save"), color) {
                            onApply(draft)
                            close()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleTabs(motionTab: Boolean, accent: Color, select: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).selectableGroup().background(Color(0xff0e1118), RoundedCornerShape(10.dp)).padding(3.dp)) {
        for (motion in listOf(false, true)) {
            val current = motion == motionTab
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .background(if (current) accent.copy(alpha = .14f) else Color.Transparent)
                    .testTag(if (motion) "hypr_tab_Motion" else "hypr_tab_Style")
                    .selectable(current, role = Role.Tab) { select(motion) }.heightIn(min = 42.dp).padding(5.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    stringResource(if (motion) R.string.hypr_motion_title else R.string.hypr_motion_style),
                    style = hyprLabel.copy(textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, color = if (current) accent else hyprLabel.color),
                )
            }
        }
    }
}

@Composable
private fun StyleAction(@StringRes title: Int, modifier: Modifier, accent: Color? = null, action: () -> Unit) {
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
private fun StylePreview(style: HyprStyle) {
    val gap = (style.gap * .6f).dp
    val shape = RoundedCornerShape((style.radius * .6f).dp)
    val focus = Color(style.accent)
    val rim = Color(style.inactive)
    val surface = Color(style.background).copy(alpha = style.opacity / 100f)
    fun Modifier.tile(color: Color) = clip(shape).background(surface)
        .then(if (style.border == 0) Modifier else Modifier.border(style.border.dp, color, shape))
    LeftToRight {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 10.dp).height(104.dp).clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(Color(0xff394668), Color(0xff191b27), Color(0xff365853)))).padding(gap),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            Box(Modifier.weight(1.25f).fillMaxHeight().tile(focus), contentAlignment = Alignment.CenterStart) {
                BasicText(">_", Modifier.padding(start = 16.dp), style = hyprLabel.copy(fontFamily = FontFamily.Monospace, color = focus))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                repeat(2) { Spacer(Modifier.fillMaxWidth().weight(1f).tile(rim)) }
            }
        }
    }
}

@Composable
private fun StyleColors(@StringRes label: Int, selected: Int, choices: List<Int>, change: (Int) -> Unit) {
    val title = stringResource(label)
    BasicText(title, style = hyprLabel)
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        for (argb in choices) {
            val chosen = argb == selected
            val hex = HyprStyle.hex(argb)
            val color = Color(argb)
            Box(
                Modifier.weight(1f).height(46.dp).testTag("hypr_$hex")
                    .semantics { contentDescription = "$title $hex" }
                    .selectable(chosen, role = Role.RadioButton) { change(argb) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(32.dp).border(if (chosen) 2.dp else 1.dp, if (chosen) Color.White else Color(0xff68717e), CircleShape)
                        .padding(if (chosen) 4.dp else 1.dp).background(color, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (chosen) Spacer(Modifier.size(8.dp).background(if (color.luminance() > .2f) Color.Black else Color.White, CircleShape))
                }
            }
        }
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
    val suffix = when (label) {
        R.string.hypr_opacity, R.string.hypr_motion_intensity -> "%"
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
                    detectHorizontalDragGestures { drag, _ ->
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
