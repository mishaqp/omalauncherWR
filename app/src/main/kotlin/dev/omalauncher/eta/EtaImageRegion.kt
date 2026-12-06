package dev.omalauncher.eta

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val ETA_IMAGE_CROP_SOURCE_MAX_EDGE = 8192
private const val ETA_IMAGE_CROP_SOURCE_MAX_PIXELS = 8_500_000
internal const val ETA_ATTACHMENT_IMAGE_EDGE = 1400

internal data class EtaImageRegion(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun pixels(width: Int, height: Int, minSide: Int = 2): EtaImagePixels? {
        if (width <= 0 || height <= 0) return null
        if (!left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite() ||
            left >= right || top >= bottom
        ) return null
        val x1 = floor(left.coerceIn(0f, 1f) * width).toInt()
        val x2 = ceil(right.coerceIn(0f, 1f) * width).toInt()
        val y1 = floor(top.coerceIn(0f, 1f) * height).toInt()
        val y2 = ceil(bottom.coerceIn(0f, 1f) * height).toInt()
        return EtaImagePixels(x1, y1, x2 - x1, y2 - y1).takeIf { it.width >= minSide && it.height >= minSide }
    }

    companion object {
        fun drag(x1: Float, y1: Float, x2: Float, y2: Float): EtaImageRegion =
            EtaImageRegion(minOf(x1, x2).coerceIn(0f, 1f), minOf(y1, y2).coerceIn(0f, 1f),
                maxOf(x1, x2).coerceIn(0f, 1f), maxOf(y1, y2).coerceIn(0f, 1f))
    }
}

internal data class EtaImagePixels(val x: Int, val y: Int, val width: Int, val height: Int)

internal data class EtaImageViewport(val width: Int, val height: Int, val crop: EtaImagePixels? = null)

internal fun etaImageFit(width: Int, height: Int, maxEdge: Int): EtaImageViewport =
    etaScaledImage(width, height, minOf(1.0, maxEdge.coerceAtLeast(1).toDouble() / maxOf(width, height)))

internal fun etaImageCropViewport(width: Int, height: Int, region: EtaImageRegion): EtaImageViewport? {
    val native = region.pixels(width, height) ?: return null
    val scale = minOf(
        1.0,
        ETA_ATTACHMENT_IMAGE_EDGE.toDouble() / maxOf(native.width, native.height),
        ETA_IMAGE_CROP_SOURCE_MAX_EDGE.toDouble() / maxOf(width, height),
        sqrt(ETA_IMAGE_CROP_SOURCE_MAX_PIXELS.toDouble() / width / height),
    )
    val viewport = EtaImageViewport((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
    val crop = region.pixels(viewport.width, viewport.height, minSide = 1) ?: return null
    return viewport.copy(crop = crop)
}

private fun etaScaledImage(width: Int, height: Int, scale: Double) =
    EtaImageViewport((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
