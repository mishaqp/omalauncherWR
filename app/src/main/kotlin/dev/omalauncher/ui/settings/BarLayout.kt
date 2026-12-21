package dev.omalauncher.ui.settings

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.SectionLabel
import dev.omalauncher.ui.keyStepped
import dev.omalauncher.ui.home.BarSymbol
import dev.omalauncher.ui.home.PromptBarSettings
import kotlin.math.roundToInt

@Composable
internal fun BarLayout(draft: BarDesign, settings: PromptBarSettings, change: (BarDesign) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically) {
        if (draft.image.isNotEmpty()) BarSymbol("image:${draft.image}", 36, Palette.accent)
        BracketAction(stringResource(R.string.bar_image), Palette.accent, Modifier.testTag("bar_background_image")) { choosing = true }
        if (draft.image.isNotEmpty()) {
            BracketAction(stringResource(R.string.style_remove), Palette.muted, Modifier.testTag("bar_clear_image")) {
                change(draft.copy(image = "", blur = 0))
            }
        }
    }
    if (choosing) {
        BarImagePicker(settings, onSelect = { id ->
            change(draft.copy(image = id))
            choosing = false
        }, onDismiss = { choosing = false }, inUse = draft.refs())
    }
    if (draft.image.isNotEmpty()) {
        BarSlider(stringResource(R.string.bar_blur), "bar_blur", draft.blur, 0..24, stringResource(R.string.bar_dp)) { change(draft.copy(blur = it)) }
    }
    BarSlider(stringResource(R.string.eta_desk_height), "bar_height", draft.height, 48..88, stringResource(R.string.bar_dp)) { change(draft.copy(height = it)) }
    BarSlider(stringResource(R.string.style_opacity), "bar_opacity", draft.opacity, 0..100, "%") { change(draft.copy(opacity = it)) }
    BarSlider(stringResource(R.string.style_corners), "bar_radius", draft.radius, 0..32, stringResource(R.string.bar_dp)) { change(draft.copy(radius = it)) }
    BarSlider(stringResource(R.string.style_border_width), "bar_border_width", draft.borderWidth, 0..3, stringResource(R.string.bar_dp)) {
        change(draft.copy(borderWidth = it))
    }
    BarSlider(stringResource(R.string.bar_text_size), "bar_text_size", draft.fontSize, 12..22, stringResource(R.string.bar_sp)) { change(draft.copy(fontSize = it)) }
    SectionLabel(stringResource(R.string.style_font))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((font, title) in listOf("sans" to R.string.bar_sans, "mono" to R.string.bar_mono, "serif" to R.string.bar_serif)) {
            BarChoice(stringResource(title), "bar_font_$font", draft.font == font) { change(draft.copy(font = font)) }
        }
    }
    SectionLabel(stringResource(R.string.bar_motion))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((animation, title) in listOf("none" to R.string.style_icon_pack_none, "fade" to R.string.bar_fade, "scale" to R.string.bar_scale)) {
            BarChoice(stringResource(title), "bar_animation_$animation", draft.animation == animation) {
                change(draft.copy(animation = animation))
            }
        }
    }
}

@Composable
internal fun BarSlider(
    label: String,
    tag: String,
    value: Int,
    range: IntRange,
    unit: String,
    color: Color = Palette.accent,
    change: (Int) -> Unit,
) {
    val latest by rememberUpdatedState(change)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val span = range.last - range.first
    val text = "$value$unit"
    val track = Palette.border
    fun update(x: Float, width: Int) {
        val fraction = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        latest(range.first + (span * if (rtl) 1f - fraction else fraction).roundToInt())
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, Modifier.weight(1f), style = Mono)
        BasicText(text, Modifier.testTag("${tag}_value"), style = Mono.copy(color = color))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BracketAction("−", if (value > range.first) color else Palette.muted, Modifier.testTag("${tag}_less")) {
            if (value > range.first) change(value - 1)
        }
        Spacer(
            Modifier.weight(1f).height(36.dp).padding(horizontal = 10.dp).testTag(tag)
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    stateDescription = text
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat(), span - 1)
                    setProgress { latest(it.roundToInt().coerceIn(range)); true }
                }
                .keyStepped(vertical = false) { by, fine ->
                    val step = if (fine) 1 else maxOf(1, span / 20)
                    val next = (value + (if (rtl) -by else by) * step).coerceIn(range)
                    if (next != value) change(next)
                    next != value
                }
                .pointerInput(range, rtl) { detectTapGestures { update(it.x, size.width) } }
                .pointerInput(range, rtl) {
                    detectHorizontalDragGestures { pointer, _ ->
                        pointer.consume()
                        update(pointer.position.x, size.width)
                    }
                }
                .drawBehind {
                    val start = Offset(if (rtl) size.width else 0f, center.y)
                    val end = Offset(if (rtl) 0f else size.width, center.y)
                    val thumb = start + (end - start) * ((value - range.first).toFloat() / span)
                    drawLine(track, start, end, 4.dp.toPx(), StrokeCap.Round)
                    drawLine(color, start, thumb, 4.dp.toPx(), StrokeCap.Round)
                    drawCircle(color, 8.dp.toPx(), thumb)
                },
        )
        BracketAction("+", if (value < range.last) color else Palette.muted, Modifier.testTag("${tag}_more")) {
            if (value < range.last) change(value + 1)
        }
    }
}
