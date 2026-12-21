package dev.omalauncher.eta

import androidx.annotation.MainThread
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.runtime.WidgetInstance

@MainThread
internal fun etaWorkshopSampleInstance(
    checked: EtaWorkshopChecked, samples: Map<String, Value>, error: (String) -> Unit,
): WidgetInstance {
    val instance = etaDraftInstance(checked.program, error, {}, WidgetInstance.Preview())
    instance.previewSources(samples)
    return instance
}

@Composable
internal fun EtaWorkshopDraftPreview(name: String, checked: EtaWorkshopChecked, modifier: Modifier = Modifier,
    frame: EtaWorkshopFrameSize? = null, inputs: Map<String, Value>? = null,
) {
    key(name, checked.sha, frame, inputs) {
        var failure by remember { mutableStateOf<String?>(null) }
        val instance = remember {
            val samples = inputs ?: EtaWorkshopLabData().samples(EtaWorkshopSource.usedBy(checked.program))
            etaWorkshopSampleInstance(checked, samples) { failure = it.etaTextPrefix(2400) }
        }
        val message = failure
        if (message != null) {
            Box(modifier.padding(12.dp), contentAlignment = Alignment.Center) {
                EtaText(message, color = etaUi.danger, size = 13, maxLines = 5)
            }
        } else {
            val scope = rememberCoroutineScope()
            DisposableEffect(instance) {
                if (frame == null) instance.start(scope) { true }
                onDispose { instance.stop().invoke() }
            }
            EtaWorkshopRender(name, checked.program, instance, modifier.clipToBounds(), frame?.cells, fixed = frame != null)
        }
    }
}

internal data class EtaWorkshopFrameSize(val width: Int, val height: Int, val cells: Pair<Int, Int>?)

internal fun etaWorkshopFrameSize(
    program: Program, columns: Int, width: Int, height: Int,
): EtaWorkshopFrameSize {
    val view = etaImageFit(width, height, 2160)
    val cells = etaWorkshopSizes(program, columns).firstOrNull()
        ?: return EtaWorkshopFrameSize(view.width, view.height, null)
    val cell = minOf(view.width / columns.coerceIn(1, 12), view.height / cells.second).coerceAtLeast(1)
    return EtaWorkshopFrameSize(cell * cells.first, cell * cells.second, cells)
}
