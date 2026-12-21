package dev.omalauncher.eta

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.createBitmap
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun etaCaptureWorkshopPreview(
    window: Window, area: Rect, maxEdge: Int = ETA_CAPTURE_IMAGE_EDGE,
): ImageBitmap? = withTimeoutOrNull(1_500L) {
    val size = etaImageFit(area.width(), area.height(), maxEdge)
    suspendCancellableCoroutine { result ->
        val bitmap = createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(window, area, bitmap, { code ->
                if (code == PixelCopy.SUCCESS && result.isActive) {
                    result.resume(bitmap.asImageBitmap()) { _, _, _ -> bitmap.recycle() }
                } else {
                    bitmap.recycle()
                    if (result.isActive) result.resume(null) { _, _, _ -> }
                }
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            bitmap.recycle()
            result.resume(null) { _, _, _ -> }
        }
    }
}

internal fun etaWorkshopMarkedRegion(strokes: List<EtaImageStroke>): EtaImageRegion? {
    val points = strokes.flatMap { it.points }.filter { it.x.isFinite() && it.y.isFinite() }
    if (points.isEmpty()) return null
    fun edges(min: Float, max: Float): Pair<Float, Float> {
        val low = min.coerceIn(0f, 1f)
        val high = max.coerceIn(0f, 1f)
        val span = (high - low + .16f).coerceIn(.22f, 1f)
        val start = ((low + high - span) / 2f).coerceIn(0f, 1f - span)
        return start to (start + span).coerceAtMost(1f)
    }
    val (left, right) = edges(points.minOf { it.x }, points.maxOf { it.x })
    val (top, bottom) = edges(points.minOf { it.y }, points.maxOf { it.y })
    return EtaImageRegion(left, top, right, bottom)
}

internal suspend fun etaWorkshopEditAttachment(frame: ImageBitmap, strokes: List<EtaImageStroke>): EtaAttachment.Image =
    withContext(Dispatchers.Default) {
        val bitmap = frame.asAndroidBitmap()
        val region = etaWorkshopMarkedRegion(strokes)?.pixels(bitmap.width, bitmap.height)
        val area = region ?: EtaImagePixels(0, 0, bitmap.width, bitmap.height)
        val size = etaImageFit(area.width, area.height, ETA_ATTACHMENT_IMAGE_EDGE)
        val source = if (bitmap.config == Bitmap.Config.HARDWARE) checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false)) else bitmap
        try {
            val result = createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
            try {
                Canvas(result).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(source, Rect(area.x, area.y, area.x + area.width, area.y + area.height),
                        Rect(0, 0, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG))
                    scale(size.width.toFloat() / area.width, size.height.toFloat() / area.height)
                    translate(-area.x.toFloat(), -area.y.toFloat())
                    drawEtaImageStrokes(strokes, bitmap.width.toFloat(), bitmap.height.toFloat())
                }
                EtaAttachment.Image(if (region == null) "owl-preview.jpg" else "owl-preview-detail.jpg",
                    encodeEtaJpeg(result) { ensureActive() })
            } finally { result.recycle() }
        } finally { if (source !== bitmap) source.recycle() }
    }

@Composable
internal fun EtaWorkshopPreviewEditDialog(
    frame: ImageBitmap, visual: EtaWorkshopVisualReport?, onClose: () -> Unit, onAttach: (EtaAttachment.Image) -> Int?,
    onSelect: (String) -> Unit,
) {
    val colors = etaUi
    val scope = rememberCoroutineScope()
    val attach by rememberUpdatedState(onAttach)
    var strokes by remember(frame) { mutableStateOf(emptyList<EtaImageStroke>()) }
    var working by remember(frame) { mutableStateOf(false) }
    var error by remember(frame) { mutableStateOf<Int?>(null) }
    val close = { if (!working) onClose() }
    val title = stringResource(R.string.eta_workshop_edit_preview)
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                EtaText(title, Modifier.weight(1f), size = 17, strong = true)
                EtaIconButton(EtaIcon.Collapse, stringResource(R.string.eta_chat_back), enabled = !working, onClick = close)
            }
            val hint = if (strokes.size >= ETA_IMAGE_MAX_STROKES) R.string.eta_marker_limit else R.string.eta_workshop_edit_hint
            EtaText(stringResource(hint), Modifier.padding(horizontal = 14.dp), color = colors.secondary, size = 13)
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                EtaImageDrawing(frame, title, strokes) {
                    if (!working && strokes.size < ETA_IMAGE_MAX_STROKES) strokes = strokes + it
                    error = null
                }
            }
            val line = remember(strokes, visual) { etaWorkshopSelection(strokes, visual) }
            if (line != null) {
                val request = stringResource(R.string.eta_studio_line, line)
                EtaPill(request, enabled = !working, icon = EtaIcon.Chat, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    onSelect(request)
                }
            }
            error?.let {
                EtaText(stringResource(it), Modifier.padding(horizontal = 14.dp, vertical = 4.dp), size = 13, color = colors.danger)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (strokes.isNotEmpty()) {
                    EtaPill(stringResource(R.string.eta_marker_undo), enabled = !working, modifier = Modifier.weight(1f)) {
                        strokes = strokes.dropLast(1)
                        error = null
                    }
                }
                EtaPill(stringResource(R.string.eta_workshop_edit_attach), enabled = !working,
                    modifier = Modifier.weight(2f), primary = true) {
                    val marked = strokes
                    working = true
                    error = null
                    scope.launch {
                        try {
                            error = attach(etaWorkshopEditAttachment(frame, marked))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: OutOfMemoryError) {
                            error = R.string.eta_chat_attach_too_large
                        } catch (_: Exception) {
                            error = R.string.eta_marker_failed
                        } finally { working = false }
                    }
                }
            }
        }
    }
}
