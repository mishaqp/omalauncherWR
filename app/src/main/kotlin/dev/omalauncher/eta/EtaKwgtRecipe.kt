package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.kwgtInteger(name: String, range: IntRange): Int {
    val number = (opt(name) as? Number)?.toDouble()
    require(number != null && number == number.toInt().toDouble() && number.toInt() in range) { "$name must be an integer in $range." }
    return number.toInt()
}

internal object EtaKwgtRecipe {
    private val colors = Regex("#[0-9A-Fa-f]{8}")
    val types = listOf("text", "clock", "clockSeconds", "date", "battery", "temperature", "rect", "circle")

    fun build(base: JSONObject?, design: JSONObject, apps: Map<String, JSONObject>): JSONObject {
        design.fields("title", "width", "height", "layers", "tapApp")
        require(design.length() > 0) { "Supply at least one requested change to the design." }
        val preset = base?.let { JSONObject(it.toString()) } ?: JSONObject()
            .put("preset_info", JSONObject().put("author", "Omalauncher").put("features", "").put("description", "")
                .put("pflags", 0).put("locked", false).put("release", 1000000).put("version", 11))
            .put("preset_root", JSONObject().put("internal_type", "RootLayerModule"))
        val info = preset.getJSONObject("preset_info")
        val root = preset.getJSONObject("preset_root")
        if (base == null || design.has("title")) info.put("title", design.literal("title", 80))
        for (axis in listOf("width", "height")) {
            if (base == null || design.has(axis)) info.put(axis, design.kwgtInteger(axis, 1..8192))
        }
        if (base == null || design.has("layers")) {
            val input = design.optJSONArray("layers")
            require(input != null && input.length() in 1..48) { "Supply 1–48 KWGT layers." }
            val items = JSONArray()
            var layerTap = false
            for (i in 0 until input.length()) {
                val layer = requireNotNull(input.optJSONObject(i)) { "Layer $i must be an object." }
                items.put(layer(layer, apps))
                if (layer.has("tapApp")) layerTap = true
            }
            root.put("viewgroup_items", items)
            if (layerTap) root.replaceTaps(null, editorOnly = true)
        }
        if (design.has("tapApp")) root.replaceTaps(design.tap(apps))
        require(preset.toString().toByteArray().size <= 256 * 1024) { "The edited preset exceeds Eta's 256 KiB design limit." }
        return preset
    }

    private fun layer(layer: JSONObject, apps: Map<String, JSONObject>): JSONObject {
        val type = layer.opt("type") as? String
        require(type in types) { "Unsupported layer type. Use ${types.joinToString()}." }
        val shared = arrayOf("type", "x", "y", "color", "tapApp")
        val item = JSONObject()
        if (type == "circle" || type == "rect") {
            layer.fields(*shared, "width", "height")
            item.put("internal_type", "ShapeModule").put("shape_type", if (type == "circle") "CIRCLE" else "RECT")
                .put("shape_width", layer.kwgtInteger("width", 1..8192)).put("shape_height", layer.kwgtInteger("height", 1..8192))
        } else {
            if (type == "text") layer.fields(*shared, "text", "size", "align") else layer.fields(*shared, "size", "align")
            val expression = when (type) {
                "clock" -> "\$df(HH:mm)\$"
                "clockSeconds" -> "\$df(HH:mm:ss)\$"
                "date" -> "\$df(EEE d MMM)\$"
                "battery" -> "\$bi(level)\$%"
                "temperature" -> "\$wi(temp)\$°"
                else -> layer.literal("text", 512)
            }
            val align = if (layer.has("align")) layer.opt("align") as? String else "CENTER"
            require(align in listOf("LEFT", "CENTER", "RIGHT")) { "align must be LEFT, CENTER, or RIGHT." }
            item.put("internal_type", "TextModule").put("text_expression", expression).put("text_align", align)
                .put("text_size", if (layer.has("size")) layer.kwgtInteger("size", 1..512) else 32)
        }
        val color = if (layer.has("color")) layer.opt("color") as? String else "#FFFFFFFF"
        require(color != null && colors.matches(color)) { "Use #AARRGGBB for layer colors." }
        item.put("paint_color", color)
        for (axis in listOf("x", "y")) if (layer.has(axis)) item.put("position_offset_$axis", layer.kwgtInteger(axis, -8192..8192))
        if (layer.has("tapApp")) item.replaceTaps(layer.tap(apps))
        return item
    }

    private fun JSONObject.fields(vararg names: String) {
        require(keys().asSequence().all { it in names }) { "Unknown KWGT design field." }
    }

    private fun JSONObject.literal(key: String, max: Int): String {
        val value = opt(key) as? String
        require(value != null && value.isNotBlank() && value.length <= max && value == value.trim() && '\$' !in value && value.none(Char::isISOControl)) {
            "$key must be plain text of 1–$max characters, without control characters or formula markers."
        }
        return value
    }

    private fun JSONObject.tap(apps: Map<String, JSONObject>): JSONObject = requireNotNull(apps[opt("tapApp") as? String]) {
        "Resolve the exact tapApp component with kwgt_apps for this draft first."
    }

    private fun JSONObject.replaceTaps(tap: JSONObject?, editorOnly: Boolean = false) {
        val existing = optJSONArray("internal_events")
        val events = JSONArray()
        for (i in 0 until (existing?.length() ?: 0)) {
            val event = existing!!.optJSONObject(i)
            val replace = event?.optString("type") == "SINGLE_TAP" && (!editorOnly || event.optString("action") == "KUSTOM_ACTION" &&
                event.keys().asSequence().any { event.opt(it) == "ADVANCED_EDITOR" })
            if (!replace) events.put(existing.get(i))
        }
        if (tap != null) events.put(JSONObject(tap.toString()))
        if (events.length() == 0) remove("internal_events") else put("internal_events", events)
    }
}
