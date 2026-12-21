package dev.omalauncher.eta

import android.graphics.Rect
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.files.lineStarts
import dev.omalauncher.ui.home.LocalOffscreen
import dev.omalauncher.ui.home.WidgetScreenPanel
import dev.omalauncher.ui.home.WidgetTile
import dev.omalauncher.ui.keyStepped
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.render.LocalStillPreview
import dev.omalauncher.widgets.render.LocalTextInspection
import dev.omalauncher.widgets.runtime.WidgetInstance
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate

@Composable
internal fun EtaWorkshopLab(
    name: String, program: Program, instance: WidgetInstance,
    modifier: Modifier = Modifier, source: String, controlsHeight: Dp, onVisual: (EtaWorkshopVisualReport?) -> Unit = {},
    onBounds: (Rect?) -> Unit = {},
) {
    val columns = LauncherStyle.style[Style.COLUMNS]
    val sizes = remember(program, columns) { etaWorkshopSizes(program, columns) }
    var cells by remember(instance, sizes) { mutableStateOf(sizes.firstOrNull()) }
    val preview = instance.preview
    val sources = remember(program) { EtaWorkshopSource.usedBy(program) }
    val canTest = preview != null && sources.isNotEmpty()
    val open = preview?.screenOpen == true
    var controls by remember(instance) { mutableStateOf(false) }
    var testing by remember(instance) { mutableStateOf(false) }
    var data by remember(instance) { mutableStateOf(EtaWorkshopLabData()) }
    val currentBounds by rememberUpdatedState(onBounds)
    val measure = remember(instance, source) { EtaWorkshopVisualMeasure(program, lineStarts(source)) }
    val audit = remember(instance, sizes, open) { EtaWorkshopVisualAudit() }
    val capture = Modifier.onGloballyPositioned {
        measure.placed(it)
        val bounds = it.boundsInWindow()
        currentBounds(Rect(ceil(bounds.left).toInt(), ceil(bounds.top).toInt(), floor(bounds.right).toInt(),
            floor(bounds.bottom).toInt()).takeUnless { rect -> rect.isEmpty })
    }
    DisposableEffect(instance) {
        onDispose {
            currentBounds(null)
            if (preview?.live?.isNotEmpty() == true) instance.previewSources(emptyMap())
        }
    }
    if (testing) {
        LaunchedEffect(instance) {
            snapshotFlow { data }.conflate().collect {
                if (!testing) return@collect
                instance.previewSources(it.samples(sources))
                delay(120)
            }
        }
    }
    Column(modifier) {
        val size = if (open) null else audit.scanningAt(sizes) ?: cells
        CompositionLocalProvider(LocalTextInspection provides { element -> measure.inspect(element) }) {
            EtaWorkshopRender(name, program, instance, Modifier.fillMaxWidth().weight(1f), size, capture)
        }
        val resize = sizes.size > 1 && !open
        Row(Modifier.fillMaxWidth().heightIn(max = controlsHeight).verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = if (canTest || resize) 8.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (resize) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    EtaText(stringResource(R.string.eta_workshop_lab_size), color = etaUi.secondary, size = 12)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        sizes.forEach { option ->
                            EtaPill("${option.first} × ${option.second}", selected = cells == option) { cells = option }
                        }
                    }
                }
            }
            if (canTest) {
                val dataButton = if (resize) Modifier.widthIn(max = 156.dp) else Modifier.weight(1f, fill = false)
                EtaPill(stringResource(if (testing) R.string.eta_workshop_lab_test else R.string.eta_workshop_lab_live),
                    primary = testing, icon = if (resize) null else EtaIcon.Preferences,
                    modifier = dataButton.align(Alignment.Bottom)) { controls = true }
            }
            audit.Control(measure, size, if (resize) sizes else emptyList(), canTest || resize, onVisual)
        }
    }
    if (controls) {
        EtaMobileSheet(stringResource(R.string.eta_workshop_lab_test), onClose = { controls = false }) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).padding(horizontal = 12.dp).heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())) {
                EtaText(stringResource(R.string.eta_workshop_lab_hint), color = etaUi.secondary, size = 13)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EtaPill(stringResource(R.string.eta_workshop_lab_live), selected = !testing, modifier = Modifier.weight(1f)) {
                        testing = false
                        instance.previewSources(emptyMap())
                    }
                    EtaPill(stringResource(R.string.eta_workshop_lab_test), selected = testing, modifier = Modifier.weight(1f)) {
                        testing = true
                    }
                }
                if (testing) LabControls(sources, data) { data = it }
            }
            EtaPill(stringResource(R.string.eta_workspace_done), primary = true,
                modifier = Modifier.fillMaxWidth().padding(12.dp)) { controls = false }
        }
    }
}

@Composable
internal fun EtaWorkshopRender(
    name: String, program: Program, instance: WidgetInstance, modifier: Modifier = Modifier,
    cells: Pair<Int, Int>? = null, capture: Modifier = Modifier, fixed: Boolean = false,
) {
    val columns = LauncherStyle.style[Style.COLUMNS]
    val preview = instance.preview
    val open = !fixed && preview?.screenOpen == true
    CompositionLocalProvider(LocalOffscreen provides (fixed || LocalOffscreen.current), LocalStillPreview provides fixed) {
        BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
            val size = cells ?: remember(program, columns) { etaWorkshopSizes(program, columns).firstOrNull() }
            if (size == null) {
                Box(Modifier.fillMaxSize().then(capture)) { EtaOwlPreview(name, program, instance) }
            } else {
                val spec = remember(name, instance) { WidgetSpec(File(name), program.name, 1, 0, program) }
                LauncherDirection {
                    if (open) {
                        BackHandler { preview.screenOpen = false }
                        Box(Modifier.fillMaxSize().then(capture)) {
                            WidgetScreenPanel(spec, instance) { preview.screenOpen = false }
                        }
                    } else {
                        val cell = minOf(maxWidth / (if (fixed) size.first else columns), maxHeight / size.second)
                        WidgetTile(spec, instance, size, focused = false,
                            modifier = Modifier.size(cell * size.first, cell * size.second).then(capture),
                            onTap = { program.onTap?.run(instance.root, emptyList()) },
                            needs = emptyList(), install = null, onInstall = {}, onFix = {})
                    }
                }
            }
        }
    }
}

@Composable
private fun LabControls(sources: List<EtaWorkshopSource>, data: EtaWorkshopLabData, change: (EtaWorkshopLabData) -> Unit) {
    if (EtaWorkshopSource.Battery in sources || EtaWorkshopSource.Power in sources) {
        LabSlider(stringResource(R.string.eta_workshop_lab_level), data.level) { change(data.copy(level = it)) }
        if (EtaWorkshopSource.Battery in sources) {
            LabSlider(stringResource(R.string.eta_workshop_lab_temperature), data.temperature, -10..60, "${data.temperature} °C") {
                change(data.copy(temperature = it))
            }
        }
        EtaSettingsToggle(stringResource(R.string.eta_workshop_lab_charging), "etaLabCharging", data.charging,
            change = { change(data.copy(charging = it)) })
    }
    if (EtaWorkshopSource.Clock in sources) {
        LabSlider(stringResource(R.string.eta_workshop_lab_time), data.minute, 0..1439, data.time.toString()) {
            change(data.copy(minute = it))
        }
    }
    if (EtaWorkshopSource.Motion in sources) {
        val label = stringResource(R.string.eta_workshop_lab_tilt)
        LabSlider("$label X", data.tiltX, -100..100) { change(data.copy(tiltX = it)) }
        LabSlider("$label Y", data.tiltY, -100..100) { change(data.copy(tiltY = it)) }
    }
    if (EtaWorkshopSource.Media in sources) {
        LabSlider(stringResource(R.string.eta_workshop_lab_position), data.position) { change(data.copy(position = it)) }
        EtaSettingsToggle(stringResource(R.string.eta_workshop_lab_playing), "etaLabPlaying", data.playing,
            change = { change(data.copy(playing = it)) })
    }
    if (EtaWorkshopSource.Device in sources) {
        LabSlider(stringResource(R.string.eta_workshop_lab_android), data.sdk, 29..37, data.android) { change(data.copy(sdk = it)) }
    }
}

@Composable
private fun LabSlider(label: String, value: Int, range: IntRange = 0..100, text: String = "$value%", change: (Int) -> Unit) {
    val colors = etaUi
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latest by rememberUpdatedState(change)
    val span = range.last - range.first
    fun update(x: Float, width: Int) {
        val f = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        latest(range.first + (span * if (rtl) 1f - f else f).roundToInt())
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        EtaText(label, Modifier.weight(1f), size = 14)
        EtaText(text, color = colors.accent, size = 14, strong = true)
    }
    Spacer(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 10.dp)
        .semantics {
            contentDescription = label
            stateDescription = text
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat(), span - 1)
            setProgress { latest(it.roundToInt().coerceIn(range)); true }
        }
        .keyStepped(vertical = false) { by, fine ->
            val next = (value + (if (rtl) -by else by) * (if (fine) 1 else maxOf(1, span / 20))).coerceIn(range)
            if (next != value) latest(next)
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
            val fraction = (value - range.first).toFloat() / span
            val start = Offset(if (rtl) size.width else 0f, center.y)
            val end = Offset(if (rtl) 0f else size.width, center.y)
            val thumb = start + (end - start) * fraction
            drawLine(colors.outline, start, end, 5.dp.toPx(), StrokeCap.Round)
            drawLine(colors.accent, start, thumb, 5.dp.toPx(), StrokeCap.Round)
            drawCircle(colors.accent, 9.dp.toPx(), thumb)
        })
}
