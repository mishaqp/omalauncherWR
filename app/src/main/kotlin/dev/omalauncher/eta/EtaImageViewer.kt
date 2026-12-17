package dev.omalauncher.eta

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R
import dev.omalauncher.ui.ZoomableImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val ETA_CAPTURE_IMAGE_EDGE = 1600

internal fun etaPreviewSample(longest: Int, maxEdge: Int): Int {
    var sample = 1
    val edge = maxEdge.coerceAtLeast(1)
    while (longest.toLong() > sample.toLong() * edge * 2 && sample < 1 shl 28) sample *= 2
    return sample
}

private enum class EtaImageViewerMode { View, Crop, Mark }

@Composable
internal fun EtaImageViewer(
    key: Any, title: String, load: suspend () -> ImageBitmap?,
    actionLabel: String? = null, onAction: (() -> Unit)? = null,
    onCrop: ((EtaImageRegion) -> Int?)? = null, onMark: ((List<EtaImageStroke>) -> Int?)? = null,
    onClose: () -> Unit,
) {
    val colors = etaUi
    val result by key(key) { produceState<Pair<Boolean, ImageBitmap?>>(false to null) { value = true to load() } }
    var mode by remember(key) { mutableStateOf(EtaImageViewerMode.View) }
    var selection by remember(key, mode) { mutableStateOf<EtaImageRegion?>(null) }
    var strokes by remember(key, mode) { mutableStateOf(emptyList<EtaImageStroke>()) }
    var editError by remember(key, mode) { mutableStateOf<Int?>(null) }
    val back = { if (mode == EtaImageViewerMode.View) onClose() else mode = EtaImageViewerMode.View }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()) {
            val image = result.second
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                val heading = when (mode) {
                    EtaImageViewerMode.View -> title
                    EtaImageViewerMode.Crop -> stringResource(R.string.eta_crop_select)
                    EtaImageViewerMode.Mark -> stringResource(R.string.eta_marker_tool)
                }
                EtaText(heading, Modifier.weight(1f), size = 17, strong = true, maxLines = 1)
                EtaIconButton(
                    if (mode == EtaImageViewerMode.View) EtaIcon.Close else EtaIcon.Collapse,
                    stringResource(R.string.eta_chat_back), onClick = back,
                )
            }
            val hint = when (mode) {
                EtaImageViewerMode.View -> null
                EtaImageViewerMode.Crop -> R.string.eta_crop_drag
                EtaImageViewerMode.Mark -> if (strokes.size < ETA_IMAGE_MAX_STROKES) R.string.eta_marker_draw else R.string.eta_marker_limit
            }
            if (hint != null) EtaText(stringResource(hint), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = colors.secondary, size = 14)
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                when {
                    image != null -> when (mode) {
                        EtaImageViewerMode.View -> ZoomableImage(image, title, Modifier.fillMaxSize())
                        EtaImageViewerMode.Crop -> EtaImageSelection(image, title, selection) {
                            selection = it
                            editError = null
                        }
                        EtaImageViewerMode.Mark -> EtaImageDrawing(image, title, strokes) {
                            if (strokes.size < ETA_IMAGE_MAX_STROKES) strokes = strokes + it
                            editError = null
                        }
                    }
                    !result.first -> EtaTypingIndicator()
                    else -> EtaText(stringResource(R.string.eta_chat_capture_unavailable), Modifier.padding(16.dp), color = colors.secondary)
                }
            }
            editError?.let {
                EtaText(stringResource(it), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), size = 13, color = colors.danger)
            }
            if (image != null) when (mode) {
                EtaImageViewerMode.Crop -> if (onCrop != null) {
                    EtaPill(stringResource(R.string.eta_crop_attach_pair), enabled = selection?.pixels(image.width, image.height) != null,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), primary = true, icon = EtaIcon.Plus) {
                        val region = selection ?: return@EtaPill
                        editError = onCrop(region)
                        if (editError == null) onClose()
                    }
                }
                EtaImageViewerMode.Mark -> if (onMark != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EtaPill(stringResource(R.string.eta_marker_undo), enabled = strokes.isNotEmpty(), modifier = Modifier.weight(1f)) {
                            strokes = strokes.dropLast(1)
                            editError = null
                        }
                        EtaPill(stringResource(R.string.eta_marker_apply), enabled = strokes.isNotEmpty(),
                            modifier = Modifier.weight(2f), primary = true, icon = EtaIcon.Check) {
                            if (strokes.isEmpty()) return@EtaPill
                            editError = onMark(strokes)
                            if (editError == null) onClose()
                        }
                    }
                }
                EtaImageViewerMode.View -> EtaImageViewerActions(
                    actionLabel, onAction,
                    onCrop?.let { { mode = EtaImageViewerMode.Crop } },
                    onMark?.let { { mode = EtaImageViewerMode.Mark } },
                )
            }
        }
    }
}

@Composable
private fun EtaImageViewerActions(
    actionLabel: String?, onAction: (() -> Unit)?, selectCrop: (() -> Unit)?, selectMarker: (() -> Unit)?,
) {
    val primary = actionLabel != null && onAction != null
    if (!primary && selectCrop == null && selectMarker == null) return
    val separatePrimary = primary && selectCrop != null && selectMarker != null
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (separatePrimary) {
            EtaPill(actionLabel, modifier = Modifier.fillMaxWidth(), primary = true, icon = EtaIcon.Plus, onClick = onAction)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!separatePrimary && actionLabel != null && onAction != null) {
                EtaPill(actionLabel, modifier = Modifier.weight(1f), primary = true, icon = EtaIcon.Plus, onClick = onAction)
            }
            if (selectCrop != null) {
                EtaPill(stringResource(R.string.eta_crop_select), modifier = Modifier.weight(1f), icon = EtaIcon.Crop, onClick = selectCrop)
            }
            if (selectMarker != null) {
                EtaPill(stringResource(R.string.eta_marker_tool), modifier = Modifier.weight(1f), onClick = selectMarker)
            }
        }
    }
}

@Composable
private fun EtaImageSelection(
    image: ImageBitmap, title: String, selection: EtaImageRegion?, onSelect: (EtaImageRegion?) -> Unit,
) {
    val update by rememberUpdatedState(onSelect)
    val stroke = etaUi.accent
    val cropInput = Modifier.pointerInput(image) {
        var start = Offset.Zero
        fun select(end: Offset) {
            if (size.width > 0 && size.height > 0) {
                update(EtaImageRegion.drag(start.x / size.width, start.y / size.height,
                    end.x / size.width, end.y / size.height))
            }
        }
        detectDragGestures(
            orientationLock = null,
            onDragStart = { first, _, _ ->
                start = first.position
                update(null)
            },
            onDragEnd = { select(it.position) },
            onDragCancel = { update(null) },
        ) { change, _ ->
            change.consume()
            select(change.position)
        }
    }
    EtaImageEditSurface(image, title, cropInput) {
        if (selection != null) {
            Canvas(Modifier.matchParentSize()) {
                val (left, top, right, bottom) = selection
                val x1 = left * size.width
                val x2 = right * size.width
                val y1 = top * size.height
                val y2 = bottom * size.height
                val shade = Color.Black.copy(alpha = .55f)
                drawRect(shade, size = Size(size.width, y1))
                drawRect(shade, topLeft = Offset(0f, y2), size = Size(size.width, size.height - y2))
                drawRect(shade, topLeft = Offset(0f, y1), size = Size(x1, y2 - y1))
                drawRect(shade, topLeft = Offset(x2, y1), size = Size(size.width - x2, y2 - y1))
                drawRect(Color.Black, topLeft = Offset(x1, y1), size = Size(x2 - x1, y2 - y1), style = Stroke(3.dp.toPx()))
                drawRect(stroke, topLeft = Offset(x1, y1), size = Size(x2 - x1, y2 - y1), style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

@Composable
internal fun EtaImageDrawing(
    image: ImageBitmap, title: String, strokes: List<EtaImageStroke>, onStroke: (EtaImageStroke) -> Unit,
) {
    val update by rememberUpdatedState(onStroke)
    val current = remember(image) { mutableStateListOf<EtaImagePoint>() }
    val drawInput = if (strokes.size >= ETA_IMAGE_MAX_STROKES) Modifier else Modifier.pointerInput(image) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val start = EtaImagePoint.normalized(down.position.x, down.position.y, size.width, size.height) ?: return@awaitEachGesture
            current.add(start)
            down.consume()
            try {
                while (true) {
                    val changes = awaitPointerEvent().changes
                    if (changes.any { it.id != down.id && it.pressed }) break
                    val change = changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    EtaImagePoint.normalized(change.position.x, change.position.y, size.width, size.height)?.let {
                        current.appendEtaImagePoint(it)
                    }
                    change.consume()
                    if (!change.pressed) {
                        update(EtaImageStroke(current.toList()))
                        break
                    }
                }
            } finally {
                current.clear()
            }
        }
    }
    EtaImageEditSurface(image, title, drawInput) {
        Canvas(Modifier.matchParentSize()) {
            drawIntoCanvas { it.nativeCanvas.drawEtaImageStrokes(strokes, size.width, size.height, current) }
        }
    }
}

@Composable
private fun EtaImageEditSurface(
    image: ImageBitmap, title: String, modifier: Modifier, content: @Composable BoxScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val scale = minOf(maxWidth.value / image.width, maxHeight.value / image.height)
        Box(Modifier.size((image.width * scale).dp, (image.height * scale).dp).clipToBounds().then(modifier)) {
            Image(image, contentDescription = title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            content()
        }
    }
}

internal suspend fun decodeEtaImage(bytes: ByteArray, maxEdge: Int): ImageBitmap? = withContext(Dispatchers.Default) {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    options.inSampleSize = etaPreviewSample(maxOf(options.outWidth, options.outHeight), maxEdge)
    options.inJustDecodeBounds = false
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}
