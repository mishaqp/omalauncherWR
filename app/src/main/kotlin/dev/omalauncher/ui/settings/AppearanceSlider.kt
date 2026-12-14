package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.keyStepped
import kotlin.math.roundToInt

internal fun sliderValue(x: Float, width: Float, edge: Float, range: IntRange): Int {
    val fraction = ((x - edge) / (width - 2 * edge).coerceAtLeast(1f)).coerceIn(0f, 1f)
    return range.first + (fraction * (range.last - range.first)).roundToInt()
}

@Composable
internal fun AppearanceSlider(
    @StringRes label: Int, value: Int, range: IntRange,
    unit: String = " dp", firstLabel: String? = null, onChange: (Int) -> Unit,
) {
    val title = stringResource(label)
    val display = if (value == range.first && firstLabel != null) firstLabel else "$value$unit"
    val updated by rememberUpdatedState(onChange)
    val selected by rememberUpdatedState(value)
    val accent = Palette.accent
    val track = Palette.border
    val thumb = 9.dp
    val span = range.last - range.first
    fun choose(next: Int): Boolean {
        val v = next.coerceIn(range)
        if (v == selected) return false
        updated(v)
        return true
    }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText(title, Modifier.weight(1f), style = Mono.copy(color = Palette.foreground))
            BasicText(display, Modifier.padding(start = 8.dp), style = Mono.copy(color = accent))
        }
        Spacer(
            Modifier.fillMaxWidth().height(44.dp)
                .semantics {
                    contentDescription = title
                    stateDescription = display
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat(), span - 1)
                    setProgress { choose(it.roundToInt()) }
                }
                .keyStepped(vertical = false) { by, _ -> choose(value + by) }
                .pointerInput(label, range) { detectTapGestures { choose(sliderValue(it.x, size.width.toFloat(), thumb.toPx(), range)) } }
                .pointerInput(label, range) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        choose(sliderValue(change.position.x, size.width.toFloat(), thumb.toPx(), range))
                    }
                }
                .drawBehind {
                    val edge = thumb.toPx().coerceAtMost(size.width / 2)
                    val start = Offset(edge, center.y)
                    val end = Offset(size.width - edge, center.y)
                    val point = start + (end - start) * ((value - range.first).toFloat() / span)
                    drawLine(track, start, end, 3.dp.toPx(), StrokeCap.Round)
                    drawLine(accent, start, point, 3.dp.toPx(), StrokeCap.Round)
                    drawCircle(accent, edge, point)
                },
        )
    }
}
