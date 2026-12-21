package dev.omalauncher.linux

internal class ScreenCheck(val condition: String, private val id: Int? = null, private val value: String = "") {
    fun state(view: ScreenView): String {
        if (view.cut) return "partial"
        if (condition == "visible") {
            val matches = view.listed().count { (_, node) ->
                node.res == value || node.said.any { it.equals(value, ignoreCase = true) }
            }
            return when (matches) {
                0 -> "not_observed"
                1 -> "matched"
                else -> "ambiguous"
            }
        }
        val at = view.ids.indices.singleOrNull { view.ids[it] == id } ?: return "not_observed"
        val node = view.nodes[at]
        val found = when (condition) {
            "focus" -> node.focused
            "selected" -> node.selected
            "checked" -> node.checked == true
            "unchecked" -> node.checked == false
            "field" -> node.edit && node.text == value
            "range" -> node.range?.now?.let { it == value.toFloatOrNull() } == true
            else -> false
        }
        return if (found) "matched" else "not_observed"
    }

    companion object {
        fun parse(args: List<String>): ScreenCheck? {
            val name = args.firstOrNull() ?: return null
            if (name == "visible" && args.size == 2 && validScreenQuery(args[1])) return ScreenCheck(name, value = args[1])
            val id = args.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
            return when (name) {
                "focus", "selected", "checked", "unchecked" -> if (args.size == 2) ScreenCheck(name, id) else null
                "field" -> if (args.size == 3 && args[2].length <= 1800) ScreenCheck(name, id, args[2]) else null
                "range" -> if (args.size == 3 && args[2].toFloatOrNull()?.isFinite() == true) ScreenCheck(name, id, args[2]) else null
                else -> null
            }
        }
    }
}

internal fun validScreenQuery(text: String) = text.length in 1..200 && text.isNotBlank() &&
    text.none { it.isISOControl() || it.category == CharCategory.FORMAT }
