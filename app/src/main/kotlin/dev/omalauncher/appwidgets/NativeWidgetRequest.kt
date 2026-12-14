package dev.omalauncher.appwidgets

import org.json.JSONObject

internal fun androidWidgetCommand(words: List<String>): JSONObject {
    require(words.isNotEmpty()) { "Choose list, inspect, preview, apply or status." }
    val action = words.first()
    val args = JSONObject().put("action", action)
    if (action == "apply" || action == "status") {
        require(words.size == 2) { "Pass just the preview plan." }
        return args.put("plan", words[1])
    }
    require(words.size % 2 == 1) { "A widget option needs a value." }
    for (i in 1 until words.size step 2) {
        val key = when (words[i]) {
            "--provider" -> "provider_id"
            "--widget" -> "widget_id"
            "--page", "--query", "--offset", "--x", "--y", "--w", "--h" -> words[i].drop(2)
            else -> throw IllegalArgumentException("Unknown widget option.")
        }
        require(!args.has(key)) { "Duplicate widget option." }
        val value = words[i + 1]
        when (key) {
            "provider_id", "widget_id", "query" -> args.put(key, value)
            else -> args.put(key, requireNotNull(value.toIntOrNull()) { "Expected integer for $key." })
        }
    }
    return args
}

internal data class NativeWidgetRequest(
    val action: String,
    val page: Int?,
    val query: String,
    val offset: Int,
    val provider: String?,
    val widget: String?,
    val x: Int?,
    val y: Int?,
    val w: Int?,
    val h: Int?,
    val plan: String?,
) {
    companion object {
        fun parse(args: JSONObject): NativeWidgetRequest {
            fun number(key: String, min: Int = 0): Int? {
                if (!args.has(key)) return null
                return requireNotNull((args.opt(key) as? Int)?.takeIf { it >= min }) { "Expected integer >= $min for $key." }
            }
            fun text(key: String): String? {
                if (!args.has(key)) return null
                return requireNotNull((args.opt(key) as? String)?.takeIf { value ->
                    value.length <= 160 && value.none(Char::isISOControl) && (key == "query" || value.isNotBlank())
                }) { "Invalid $key." }
            }
            val action = text("action") ?: throw IllegalArgumentException("Missing action.")
            val keys = when (action) {
                "list" -> setOf("page", "query", "offset")
                "inspect" -> setOf("page")
                "preview" -> {
                    require(args.has("provider_id") != args.has("widget_id")) { "Choose one provider_id or widget_id." }
                    require(args.has("x") == args.has("y")) { "Supply both x and y." }
                    setOf("page", "provider_id", "widget_id", "x", "y", "w", "h")
                }
                "apply", "status" -> {
                    require(args.has("plan")) { "Missing plan." }
                    setOf("plan")
                }
                else -> throw IllegalArgumentException("Choose list, inspect, preview, apply or status.")
            }
            require(args.keys().asSequence().all { it == "action" || it in keys }) { "Unexpected widget parameter." }
            return NativeWidgetRequest(action, number("page", 1), text("query").orEmpty().trim(), number("offset") ?: 0,
                text("provider_id"), text("widget_id"), number("x"), number("y"), number("w", 1), number("h", 1), text("plan"))
        }
    }
}
