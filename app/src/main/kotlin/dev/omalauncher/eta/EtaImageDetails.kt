package dev.omalauncher.eta

import android.graphics.BitmapFactory
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

private const val SIDE = 16

internal fun EtaAttachment.Image.etaImageDetails(): JSONObject {
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)) { "Cannot read this reference image." }
    return try {
        etaImageDetails(bitmap.width, bitmap.height, bitmap::getPixel)
    } finally {
        bitmap.recycle()
    }
}

internal fun etaImageDetails(width: Int, height: Int, pixel: (Int, Int) -> Int): JSONObject {
    val aspect = width.toDouble() / height
    val samples = IntArray(SIDE * SIDE) { i ->
        val x = ((i % SIDE + .5) * width / SIDE).toInt()
        val y = ((i / SIDE + .5) * height / SIDE).toInt()
        pixel(x, y) and 0xffffff
    }
    val palette = samples.groupBy { it and 0xe0e0e0 }.values.sortedByDescending { it.size }.take(6)
    val colors = palette.map { group ->
        val average = (0..16 step 8).sumOf { shift -> (group.sumOf { it shr shift and 255 } / group.size) shl shift }
        JSONObject().put("rgb", "#" + average.toString(16).padStart(6, '0')).put("samples", group.size)
    }
    val brightness = " .:-=+*#%@"
    val rows = samples.toList().chunked(SIDE).map { row -> row.joinToString("") { rgb ->
        val level = (rgb shr 16 and 255) * 3 + (rgb shr 8 and 255) * 6 + (rgb and 255)
        brightness[level * brightness.lastIndex / 2550].toString()
    } }
    return JSONObject().put("aspect_x100", (aspect * 100).roundToInt()).put("palette", JSONArray(colors))
        .put("brightness_dark_to_light", JSONArray(rows))
        .put("width", width).put("height", height)
}
