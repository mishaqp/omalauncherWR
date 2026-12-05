package dev.omalauncher.eta

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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

@Composable
internal fun EtaImageViewer(
    key: Any, title: String, load: suspend () -> ImageBitmap?,
    actionLabel: String? = null, onAction: (() -> Unit)? = null,
    onCrop: ((EtaImageRegion) -> Int?)? = null, onClose: () -> Unit,
) {
    val colors = etaUi
    val result by produceState<Pair<Boolean, ImageBitmap?>>(false to null, key) { value = true to load() }
    var cropping by remember(key) { mutableStateOf(false) }
    var selection by remember(key, cropping) { mutableStateOf<EtaImageRegion?>(null) }
    var cropError by remember(key, cropping) { mutableStateOf<Int?>(null) }
    val back = { if (cropping) cropping = false else onClose() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()) {
            val image = result.second
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                EtaText(if (cropping) stringResource(R.string.eta_crop_select) else title,
                    Modifier.weight(1f), size = 17, strong = true, maxLines = 1)
                EtaIconButton(if (cropping) EtaIcon.Collapse else EtaIcon.Close, stringResource(R.string.eta_chat_back), onClick = back)
            }
            if (cropping) {
                EtaText(stringResource(R.string.eta_crop_drag), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = colors.secondary, size = 14)
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                when {
                    image != null && cropping -> EtaImageSelection(image, title, selection) {
                        selection = it
                        cropError = null
                    }
                    image != null -> ZoomableImage(image, title, Modifier.fillMaxSize())
                    !result.first -> EtaTypingIndicator()
                    else -> EtaText(stringResource(R.string.eta_chat_capture_unavailable), Modifier.padding(16.dp), color = colors.secondary)
                }
            }
            if (image != null && cropping && onCrop != null) {
                cropError?.let {
                    EtaText(stringResource(it), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), size = 13, color = colors.danger)
                }
                EtaPill(stringResource(R.string.eta_crop_attach_pair), enabled = selection?.pixels(image.width, image.height) != null,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), primary = true, icon = EtaIcon.Plus) {
                    val region = selection ?: return@EtaPill
                    cropError = onCrop(region)
                    if (cropError == null) onClose()
                }
            } else if (image != null && (onAction != null || onCrop != null)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (actionLabel != null && onAction != null) {
                        EtaPill(actionLabel, modifier = Modifier.weight(1f), primary = true, icon = EtaIcon.Plus, onClick = onAction)
                    }
                    if (onCrop != null) {
                        EtaPill(stringResource(R.string.eta_crop_select), modifier = Modifier.weight(1f), icon = EtaIcon.Crop) {
                            cropping = true
                        }
                    }
                }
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
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val scale = minOf(maxWidth.value / image.width, maxHeight.value / image.height)
        Box(
            Modifier.size((image.width * scale).dp, (image.height * scale).dp).clipToBounds().pointerInput(image) {
                var start = Offset.Zero
                detectDragGestures(
                    onDragStart = {
                        start = it
                        update(null)
                    },
                    onDragCancel = { update(null) },
                ) { change, _ ->
                    change.consume()
                    if (size.width > 0 && size.height > 0) {
                        update(EtaImageRegion.drag(start.x / size.width, start.y / size.height,
                            change.position.x / size.width, change.position.y / size.height))
                    }
                }
            },
        ) {
            Image(image, contentDescription = title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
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
}

internal suspend fun decodeEtaImage(bytes: ByteArray, maxEdge: Int): ImageBitmap? = withContext(Dispatchers.Default) {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    options.inSampleSize = etaPreviewSample(maxOf(options.outWidth, options.outHeight), maxEdge)
    options.inJustDecodeBounds = false
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}
