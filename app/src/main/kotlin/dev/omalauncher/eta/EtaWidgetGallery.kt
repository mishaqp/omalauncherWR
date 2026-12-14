package dev.omalauncher.eta

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import dev.omalauncher.appwidgets.WidgetChoice
import dev.omalauncher.appwidgets.androidWidgetChoices
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun visualHomeSpecs(canCapture: Boolean): List<EtaToolSpec> = buildList {
    add(EtaToolSpec("widget_gallery",
        "Preview samples from installed Android widget providers. Pass 1-8 provider_ids from android_widgets list OR a short " +
            "app/title query with optional offset. For on-device comparison pass a 1-based reference image from this turn and " +
            "optionally crop [left,top,right,bottom] in 0..1000 units. Returns ranked color/layout differences for this batch " +
            "and up to eight numbered samples on image-capable connections. No binding, no downloads.",
        JSONObject("""
        {"type":"object","additionalProperties":false,"properties":{
          "provider_ids":{"type":"array","minItems":1,"maxItems":8,"items":{"type":"string"}},
          "query":{"type":"string"},"offset":{"type":"integer","minimum":0},"reference":{"type":"integer","minimum":1,"maximum":2},
          "crop":{"type":"array","minItems":4,"maxItems":4,"items":{"type":"integer","minimum":0,"maximum":1000}}}}
        """)))
    if (canCapture) add(EtaToolSpec("home_capture",
        "Ask the user to share one current launcher frame for visual verification of the active main grid. " +
            "Text-only connections receive pixel statistics only. Respect denial.",
        JSONObject("""{"type":"object","additionalProperties":false,"required":["page"],"properties":{"page":{"type":"integer","minimum":1}}}""")))
}

private const val THUMB = 216
private const val BATCH = 24

private fun Bitmap.measure(crop: IntArray? = null) = etaVisualSample(width, height, crop, ::getPixel)

private inline fun <T> EtaAttachment.Image.decoded(block: (Bitmap) -> T): T {
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)) { "Cannot read this reference image." }
    return try { block(bitmap) } finally { bitmap.recycle() }
}

internal fun EtaAttachment.Image.etaImageDetails() = decoded {
    it.measure().details().put("width", it.width).put("height", it.height)
}

private data class Sample(
    val choice: WidgetChoice, val bitmap: Bitmap?, val appearance: EtaVisualSample?, val distance: Int?,
)

private fun WidgetChoice.thumbnail(context: Context): Bitmap? {
    val drawable = info.loadPreviewImage(context, context.resources.displayMetrics.densityDpi) ?: return null
    val w = drawable.intrinsicWidth
    val h = drawable.intrinsicHeight
    if (w <= 0 || h <= 0) return null
    val scale = THUMB.toDouble() / maxOf(w, h)
    val result = createBitmap((w * scale).roundToInt().coerceAtLeast(1),
        (h * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    try {
        result.eraseColor(Color.BLACK)
        drawable.setBounds(0, 0, result.width, result.height)
        drawable.draw(Canvas(result))
        return result
    } catch (failure: Exception) {
        result.recycle()
        throw failure
    }
}

private fun gallerySheet(items: List<Sample>): EtaAttachment.Image? {
    if (items.none { it.bitmap != null }) return null
    val columns = minOf(items.size, 4)
    val rowHeight = THUMB + 30
    val sheet = createBitmap(columns * THUMB, ((items.size + columns - 1) / columns) * rowHeight, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(sheet)
        canvas.drawColor(0xff202124.toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 21f; color = Color.WHITE }
        for ((index, sample) in items.withIndex()) {
            val left = index % columns * THUMB
            val top = index / columns * rowHeight
            val bitmap = sample.bitmap
            if (bitmap != null) {
                val x = left + (THUMB - bitmap.width) / 2
                val y = top + (THUMB - bitmap.height) / 2
                canvas.drawBitmap(bitmap, null, Rect(x, y, x + bitmap.width, y + bitmap.height), null)
            }
            canvas.drawText((index + 1).toString() + if (bitmap == null) "  —" else "", left + 6f, top + THUMB + 22f, paint)
        }
        for (quality in listOf(88, 65, 40)) {
            val output = ByteArrayOutputStream()
            if (sheet.compress(Bitmap.CompressFormat.JPEG, quality, output) && output.size() <= 350 * 1024) {
                return EtaAttachment.Image("widget-gallery.jpg", output.toByteArray())
            }
        }
        return null
    } finally { sheet.recycle() }
}

internal suspend fun etaWidgetGallery(
    context: Context, args: JSONObject, images: List<EtaAttachment.Image>, vision: Boolean,
): EtaToolResult = withContext(Dispatchers.IO) {
    val request = etaGalleryQuery(args, images.size)
    val reference = request.reference?.let { images[it].decoded { bitmap -> bitmap.measure(request.crop) } }
    val catalog = androidWidgetChoices(context, personalOnly = true)
    val query = request.query
    val matches = if (query != null) catalog.filter { it.matches(query) } else {
        val byId = catalog.associateBy { it.id }
        request.ids.map { requireNotNull(byId[it]) { "Provider changed. Refresh android_widgets list." } }
    }
    val start = request.offset.coerceAtMost(matches.size)
    val batch = matches.drop(start).take(if (reference == null) 8 else BATCH)
    val samples = mutableListOf<Sample>()
    try {
        for (item in batch) {
            currentCoroutineContext().ensureActive()
            val preview = try { item.thumbnail(context) } catch (_: RuntimeException) { null }
            val profile = preview?.measure()
            samples.add(Sample(item, preview, profile, profile?.let { reference?.distance(it) }))
        }
        val ordered = if (reference == null) samples else samples.sortedBy { it.distance ?: Int.MAX_VALUE }
        val first = ordered.take(8)
        val sheet = if (vision) gallerySheet(first) else null
        val rows = JSONArray()
        for ((index, entry) in ordered.withIndex()) {
            val item = entry.choice
            val row = JSONObject().put("provider_id", item.id).put("app", item.app.filterNot(Char::isISOControl).take(100))
                .put("title", item.title.filterNot(Char::isISOControl).take(100))
                .put("preview_available", entry.bitmap != null).putOpt("distance", entry.distance)
            if (index < first.size) {
                if (sheet != null) row.put("sheet_position", index + 1)
                row.putOpt("visual", entry.appearance?.details())
            }
            rows.put(row)
        }
        val next = start + batch.size
        val report = JSONObject().put("candidates", rows).put("matching_providers", matches.size)
            .put("image_attached", sheet != null).putOpt("next_offset", next.takeIf { it < matches.size })
            .put("note", "Installed provider samples only. Lower distance means closer color, rough shape and aspect in this batch. " +
                "Appearance after configuration may differ. Missing previews are unknown.")
        EtaToolResult(report.toString(), image = sheet)
    } finally { samples.forEach { it.bitmap?.recycle() } }
}
