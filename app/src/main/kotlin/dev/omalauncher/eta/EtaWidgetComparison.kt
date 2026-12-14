package dev.omalauncher.eta

import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

internal data class EtaGalleryQuery(
    val ids: List<String>, val query: String?, val offset: Int, val reference: Int?, val crop: IntArray?,
)

internal fun etaGalleryCrop(value: JSONArray): IntArray {
    require(value.length() == 4) { "Use [left,top,right,bottom] in thousandths." }
    val box = IntArray(4) { requireNotNull((value.opt(it) as? Int)?.takeIf { v -> v in 0..1000 }) }
    require(box[0] < box[2] && box[1] < box[3]) { "The crop must have positive area." }
    return box
}

internal fun etaGalleryQuery(args: JSONObject, imageCount: Int): EtaGalleryQuery {
    require(args.only("provider_ids", "query", "offset", "reference", "crop"))
    require(args.has("provider_ids") != args.has("query")) { "Choose provider_ids or a query." }
    val ids = if (args.has("provider_ids")) {
        val array = requireNotNull(args.optJSONArray("provider_ids"))
        require(array.length() in 1..8 && !args.has("offset")) { "Choose 1 to 8 provider IDs, without offset." }
        val pattern = Regex("[0-9a-f]{32}")
        List(array.length()) { requireNotNull((array.opt(it) as? String)?.takeIf(pattern::matches)) }
            .also { require(it.distinct().size == it.size) }
    } else emptyList()
    val query = if (ids.isNotEmpty()) null else requireNotNull((args.opt("query") as? String)?.trim()?.takeIf {
        it.length in 1..160 && it.none(Char::isISOControl)
    }) { "Choose a short widget name or app." }
    val offset = if (args.has("offset")) requireNotNull((args.opt("offset") as? Int)?.takeIf { it >= 0 }) else 0
    val reference = if (args.has("reference")) {
        requireNotNull((args.opt("reference") as? Int)?.takeIf { it in 1..imageCount }) { "Choose a current image, starting at 1." } - 1
    } else null
    val crop = if (args.has("crop")) {
        require(reference != null) { "Choose a reference before cropping." }
        etaGalleryCrop(requireNotNull(args.optJSONArray("crop")))
    } else null
    return EtaGalleryQuery(ids, query, offset, reference, crop)
}

private const val SIDE = 16

internal class EtaVisualSample(private val samples: IntArray, private val aspect: Double) {
    fun distance(other: EtaVisualSample): Int {
        var difference = 0
        for (i in samples.indices) {
            for (shift in 0..16 step 8) {
                difference += abs((samples[i] shr shift and 255) - (other.samples[i] shr shift and 255))
            }
        }
        val shape = abs(aspect - other.aspect) / maxOf(aspect, other.aspect)
        return (difference.toDouble() / (3 * samples.size) + 32 * shape).roundToInt()
    }

    fun details(): JSONObject {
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
    }
}

internal fun etaVisualSample(width: Int, height: Int, crop: IntArray?, pixel: (Int, Int) -> Int): EtaVisualSample {
    val (left, top, right, bottom) = crop ?: intArrayOf(0, 0, 1000, 1000)
    val pixels = IntArray(SIDE * SIDE)
    for (i in pixels.indices) {
        val x = ((left + (i % SIDE + .5) * (right - left) / SIDE) * width / 1000).toInt()
        val y = ((top + (i / SIDE + .5) * (bottom - top) / SIDE) * height / 1000).toInt()
        pixels[i] = pixel(x, y) and 0xffffff
    }
    return EtaVisualSample(pixels, width.toDouble() * (right - left) / (height * (bottom - top)))
}

private val panelOptions = setOf("slot", "widget_id", "panels")

internal fun etaAndroidOnlySpecs(available: List<EtaToolSpec>): List<EtaToolSpec> =
    available.filter { etaAndroidOnlyAllows(it.name, JSONObject()) }.map { spec ->
        if (spec.name != "home_page") return@map spec
        val schema = JSONObject(spec.parameters.toString())
        val properties = schema.getJSONObject("properties")
        panelOptions.forEach { properties.remove(it) }
        spec.copy(parameters = schema, description = "Inspect the active main grid. Preview requested moves, columns and rows, " +
            "bar visibility or wallpaper_image (1-based photo, 0 resets) using the inspection revision. " +
            "Review positions, apply the returned single-use plan and inspect again. Use android_widgets for Android widget changes.")
    }

internal fun etaAndroidOnlyAllows(name: String, args: JSONObject): Boolean = when (name) {
    "launcher_state", "android_widgets", "widget_gallery", "home_capture", "owl_list" -> true
    "home_page" -> panelOptions.none(args::has)
    else -> false
}
