package dev.omalauncher.eta

internal const val ETA_IMAGE_SOURCE_LIMIT = 16 * 1024 * 1024
internal const val ETA_IMAGE_MAX_STROKES = 64
internal const val ETA_IMAGE_MAX_SAVED_STROKES = 128
internal const val ETA_IMAGE_MAX_STROKE_POINTS = 1024

internal data class EtaImagePoint(val x: Float, val y: Float) {
    init {
        require(x in 0f..1f && y in 0f..1f)
    }

    companion object {
        fun normalized(x: Float, y: Float, width: Int, height: Int): EtaImagePoint? =
            if (width > 0 && height > 0 && x.isFinite() && y.isFinite()) {
                EtaImagePoint((x / width).coerceIn(0f, 1f), (y / height).coerceIn(0f, 1f))
            } else null
    }
}

internal data class EtaImageStroke(val points: List<EtaImagePoint>) {
    init {
        require(points.size in 1..ETA_IMAGE_MAX_STROKE_POINTS)
    }
}

internal data class EtaImageEditSource(val bytes: ByteArray, val strokes: List<EtaImageStroke> = emptyList()) {
    init {
        require(bytes.size in 1..ETA_IMAGE_SOURCE_LIMIT)
        require(strokes.size <= ETA_IMAGE_MAX_SAVED_STROKES)
    }
}

internal fun MutableList<EtaImagePoint>.appendEtaImagePoint(point: EtaImagePoint) {
    if (lastOrNull() == point) return
    if (size >= ETA_IMAGE_MAX_STROKE_POINTS) {
        val last = last()
        val retained = size / 2
        for (index in 1 until retained) this[index] = this[index * 2]
        this[retained] = last
        subList(retained + 1, size).clear()
    }
    add(point)
}
