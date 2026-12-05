package dev.omalauncher.eta

import kotlin.math.ceil
import kotlin.math.floor

internal data class EtaImageRegion(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun pixels(width: Int, height: Int): EtaImagePixels? {
        if (width <= 0 || height <= 0) return null
        val x1 = floor(left.coerceIn(0f, 1f) * width).toInt()
        val x2 = ceil(right.coerceIn(0f, 1f) * width).toInt()
        val y1 = floor(top.coerceIn(0f, 1f) * height).toInt()
        val y2 = ceil(bottom.coerceIn(0f, 1f) * height).toInt()
        return EtaImagePixels(x1, y1, x2 - x1, y2 - y1).takeIf { it.width >= 2 && it.height >= 2 }
    }

    companion object {
        fun drag(x1: Float, y1: Float, x2: Float, y2: Float): EtaImageRegion =
            EtaImageRegion(minOf(x1, x2).coerceIn(0f, 1f), minOf(y1, y2).coerceIn(0f, 1f),
                maxOf(x1, x2).coerceIn(0f, 1f), maxOf(y1, y2).coerceIn(0f, 1f))
    }
}

internal data class EtaImagePixels(val x: Int, val y: Int, val width: Int, val height: Int)
