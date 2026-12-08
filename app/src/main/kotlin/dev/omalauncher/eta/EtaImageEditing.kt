package dev.omalauncher.eta

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val JPEG_LIMIT = 350 * 1024
private const val ETA_DETAIL_MIN_EDGE = 640

internal fun normalizeEtaImage(source: ByteBuffer, check: () -> Unit): ByteArray =
    renderEtaImage(source, emptyList(), check) { width, height ->
        etaImageFit(width, height, ETA_ATTACHMENT_IMAGE_EDGE)
    }.useEtaBitmap { encodeEtaJpeg(it, check) }

internal suspend fun cropEtaImage(image: EtaAttachment.Image, selection: EtaImageRegion): EtaAttachment.Image =
    withContext(Dispatchers.Default) {
        val check = { ensureActive() }
        val jpeg = withEtaEditSource(image) { source ->
            renderEtaImage(ByteBuffer.wrap(source.bytes), source.strokes, check) { width, height ->
                etaImageCropViewport(width, height, selection) ?: unreadableImage()
            }.useEtaBitmap { crop ->
                val edge = maxOf(crop.width, crop.height)
                val scale = ETA_DETAIL_MIN_EDGE.coerceAtLeast(edge).coerceAtMost(ETA_ATTACHMENT_IMAGE_EDGE).toDouble() / edge
                if (scale == 1.0) encodeEtaJpeg(crop, check)
                else Bitmap.createScaledBitmap(
                    crop, (scale * crop.width).roundToInt().coerceAtLeast(1),
                    (scale * crop.height).roundToInt().coerceAtLeast(1), true,
                ).useEtaBitmap { encodeEtaJpeg(it, check) }
            }
        }
        val stem = image.name.substringBeforeLast('.').etaTextPrefix(80)
        EtaAttachment.Image(etaAttachmentName("$stem-detail.jpg", image = true), jpeg)
    }

internal suspend fun annotateEtaImage(image: EtaAttachment.Image, strokes: List<EtaImageStroke>): EtaAttachment.Image =
    withContext(Dispatchers.Default) {
        if (strokes.size !in 1..ETA_IMAGE_MAX_STROKES) unreadableImage()
        val check = { ensureActive() }
        withEtaEditSource(image) { source ->
            val allStrokes = source.strokes + strokes
            val jpeg = renderEtaImage(ByteBuffer.wrap(source.bytes), allStrokes, check) { width, height ->
                etaImageFit(width, height, ETA_ATTACHMENT_IMAGE_EDGE)
            }.useEtaBitmap { encodeEtaJpeg(it, check) }
            val stem = image.name.substringBeforeLast('.').removeSuffix("-marked").etaTextPrefix(80)
            val editSource = if (allStrokes.size <= ETA_IMAGE_MAX_SAVED_STROKES) source.copy(strokes = allStrokes) else null
            EtaAttachment.Image(etaAttachmentName("$stem-marked.jpg", image = true), jpeg, editSource)
        }
    }

internal suspend fun decodeEtaImage(image: EtaAttachment.Image, maxEdge: Int): ImageBitmap? =
    withContext(Dispatchers.Default) {
        try {
            withEtaEditSource(image) { source ->
                renderEtaImage(ByteBuffer.wrap(source.bytes), source.strokes, { ensureActive() }) { width, height ->
                    etaImageFit(width, height, maxEdge)
                }.asImageBitmap()
            }
        } catch (_: ImageDecoder.DecodeException) {
            null
        } catch (_: EtaAttachmentLoadException) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

private inline fun <T> withEtaEditSource(image: EtaAttachment.Image, render: (EtaImageEditSource) -> T): T {
    val source = image.editSource
    if (source != null) {
        try {
            return render(source)
        } catch (_: ImageDecoder.DecodeException) {
        } catch (_: EtaAttachmentLoadException) {
        } catch (_: OutOfMemoryError) {
        }
    }
    if (image.jpeg.isEmpty()) unreadableImage()
    return try {
        render(EtaImageEditSource(image.jpeg))
    } catch (_: OutOfMemoryError) {
        throw EtaAttachmentLoadException(EtaAttachmentFailure.TooLarge)
    }
}

private fun renderEtaImage(
    source: ByteBuffer, strokes: List<EtaImageStroke>, check: () -> Unit,
    plan: (Int, Int) -> EtaImageViewport,
): Bitmap {
    check()
    lateinit var viewport: EtaImageViewport
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
        check()
        val width = info.size.width
        val height = info.size.height
        validateEtaAttachmentImage(width, height)
        viewport = plan(width, height)
        decoder.setTargetSize(viewport.width, viewport.height)
        viewport.crop?.let { decoder.setCrop(Rect(it.x, it.y, it.x + it.width, it.y + it.height)) }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = true
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }
    try {
        check()
        Canvas(bitmap).apply {
            if (bitmap.hasAlpha()) drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
            viewport.crop?.let { translate(-it.x.toFloat(), -it.y.toFloat()) }
            drawEtaImageStrokes(strokes, viewport.width.toFloat(), viewport.height.toFloat())
        }
        check()
        return bitmap
    } catch (error: Throwable) {
        bitmap.recycle()
        throw error
    }
}

internal fun Canvas.drawEtaImageStrokes(
    strokes: List<EtaImageStroke>, width: Float, height: Float, current: List<EtaImagePoint> = emptyList(),
) {
    if (strokes.isEmpty() && current.isEmpty()) return
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val lineWidth = minOf(width, height) * .014f
    val path = Path()
    fun draw(points: List<EtaImagePoint>) {
        if (points.isEmpty()) return
        val start = points[0]
        if (points.size == 1) {
            ink.style = Paint.Style.FILL
            ink.color = Color.WHITE
            drawCircle(start.x * width, start.y * height, lineWidth * .72f, ink)
            ink.color = 0xffe5253b.toInt()
            drawCircle(start.x * width, start.y * height, lineWidth * .5f, ink)
            return
        }
        path.rewind()
        path.moveTo(start.x * width, start.y * height)
        for (index in 1 until points.size) {
            val point = points[index]
            path.lineTo(point.x * width, point.y * height)
        }
        ink.style = Paint.Style.STROKE
        ink.color = Color.WHITE
        ink.strokeWidth = lineWidth * 1.44f
        drawPath(path, ink)
        ink.color = 0xffe5253b.toInt()
        ink.strokeWidth = lineWidth
        drawPath(path, ink)
    }
    strokes.forEach { draw(it.points) }
    draw(current)
}

private inline fun <T> Bitmap.useEtaBitmap(block: (Bitmap) -> T): T =
    try {
        block(this)
    } finally {
        recycle()
    }

private fun unreadableImage(): Nothing = throw EtaAttachmentLoadException(EtaAttachmentFailure.Unreadable)

internal fun encodeEtaJpeg(source: Bitmap, check: () -> Unit): ByteArray {
    var bitmap = source
    try {
        while (true) {
            for (quality in listOf(84, 66)) {
                check()
                val encoded = CappedJpeg()
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, encoded)) unreadableImage()
                if (!encoded.overflow && encoded.size() > 0) return encoded.toByteArray()
            }
            if (maxOf(bitmap.width, bitmap.height) <= 64) throw EtaAttachmentLoadException(EtaAttachmentFailure.TooLarge)
            val smaller = Bitmap.createScaledBitmap(bitmap, maxOf(1, bitmap.width * 3 / 4), maxOf(1, bitmap.height * 3 / 4), true)
            if (bitmap !== source) bitmap.recycle()
            bitmap = smaller
        }
    } finally {
        if (bitmap !== source) bitmap.recycle()
    }
}

private class CappedJpeg : ByteArrayOutputStream() {
    var overflow = false
        private set

    override fun write(b: Int) {
        if (size() >= JPEG_LIMIT) overflow = true else super.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        val remaining = JPEG_LIMIT - size()
        if (len > remaining) overflow = true
        super.write(b, off, minOf(len, remaining))
    }
}
