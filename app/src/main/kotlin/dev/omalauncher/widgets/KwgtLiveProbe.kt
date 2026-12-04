package dev.omalauncher.widgets

import org.json.JSONObject
import kotlin.math.abs

internal enum class KwgtProbeFrame(val value: String, val label: String, val color: Int) {
    BASELINE("", "baseline", 0xfff1831a.toInt()),
    ON_FIRST("on1", "on", 0xfff113cd.toInt()),
    OFF("off2", "off", 0xff28f217.toInt()),
    ON_LAST("on3", "on", 0xff13c4f1.toInt());

    val kodeColor get() = "#" + color.toUInt().toString(16).uppercase()
}

internal class KwgtLiveProbe(private val variable: String) {
    init {
        require(variable.matches(Regex("p[0-9a-f]{6,16}")))
    }

    fun preset(original: JSONObject): JSONObject = JSONObject(original.toString()).apply {
        val info = getJSONObject("preset_info")
        val span = (minOf(info.optInt("width", 300), info.optInt("height", 300)) / 3).coerceIn(12, 180)
        val read = "br($SOURCE,$variable)"
        val changes = KwgtProbeFrame.entries.drop(1).joinToString(",") { """$read="${it.value}","${it.kodeColor}"""" }
        val formula = "\$if($changes,\"${KwgtProbeFrame.BASELINE.kodeColor}\")\$"
        getJSONObject("preset_root").getJSONArray("viewgroup_items").put(JSONObject()
            .put("internal_type", "ShapeModule").put("internal_title", "Omalauncher signal probe")
            .put("shape_type", "RECT").put("shape_width", span).put("shape_height", span)
            .put("position_offset_x", 0).put("position_offset_y", 0)
            .put("paint_color", KwgtProbeFrame.BASELINE.kodeColor)
            .put("internal_toggles", JSONObject().put("paint_color", 10))
            .put("internal_formulas", JSONObject().put("paint_color", formula)))
    }

    fun extras(frame: KwgtProbeFrame) = mapOf(
        "org.kustom.action.EXT_NAME" to SOURCE,
        "org.kustom.action.VAR_NAME" to variable,
        "org.kustom.action.VAR_VALUE" to frame.value,
    )

    suspend fun verify(send: (KwgtProbeFrame) -> Unit, observe: suspend (KwgtProbeFrame) -> Boolean): List<KwgtProbeFrame> {
        val observed = mutableListOf<KwgtProbeFrame>()
        for (frame in KwgtProbeFrame.entries) {
            if (frame != KwgtProbeFrame.BASELINE) send(frame)
            if (!observe(frame)) break
            observed += frame
        }
        return observed
    }

    companion object {
        const val ACTION = "org.kustom.action.SEND_VAR"
        private const val SOURCE = "omalauncher"
    }
}

internal fun kwgtProbeMarker(pixels: IntArray): KwgtProbeFrame? = kwgtProbeMarkers(pixels).singleOrNull()

internal fun kwgtProbeMarkers(pixels: IntArray): List<KwgtProbeFrame> {
    val threshold = maxOf(12, pixels.size / 96)
    return KwgtProbeFrame.entries.filter { frame ->
        pixels.count { pixel ->
            pixel ushr 24 >= 240 && abs((pixel ushr 16 and 255) - (frame.color ushr 16 and 255)) <= 4 &&
                abs((pixel ushr 8 and 255) - (frame.color ushr 8 and 255)) <= 4 && abs((pixel and 255) - (frame.color and 255)) <= 4
        } >= threshold
    }
}

internal sealed interface KwgtProbeRollback {
    data class Reload(val archive: java.io.File) : KwgtProbeRollback
    data object Restored : KwgtProbeRollback
    data object Waiting : KwgtProbeRollback
}
