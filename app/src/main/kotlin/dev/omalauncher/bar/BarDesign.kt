package dev.omalauncher.bar

import kotlin.math.pow

internal data class BarButton(
    val icon: String,
    val tap: String,
    val hold: String = "none",
    val size: Int = 24,
)

internal data class BarDesign(
    val background: String = "#13151A",
    val color: String = "#FFFFFF",
    val muted: String = "#B0B7C8",
    val accent: String = "#B5D0FF",
    val border: String = "#35405A",
    val borderWidth: Int = 1,
    val radius: Int = 22,
    val fontSize: Int = 16,
    val font: String = "sans",
    val height: Int = 48,
    val opacity: Int = 100,
    val blur: Int = 0,
    val image: String = "",
    val agent: Boolean = true,
    val mic: Boolean = true,
    val eta: Boolean = true,
    val animation: String = "none",
    val left: List<BarButton> = emptyList(),
    val right: List<BarButton> = emptyList(),
) {
    fun refs(): Set<String> = buildSet {
        if (image.isNotEmpty()) add("image:$image")
        for (button in left + right) {
            for (ref in listOf(button.icon, button.tap, button.hold)) {
                if (ref.startsWith("image:") || ref.startsWith("app:")) add(ref)
            }
        }
    }

    fun encode() = encode(includeDefaults = false)

    fun encode(includeDefaults: Boolean): String {
        if (!valid()) return ""
        val source = buildString {
            append("""{"background":"$background","color":"$color","muted":"$muted","accent":"$accent","border":"$border"""")
            append(""","borderWidth":$borderWidth,"radius":$radius,"fontSize":$fontSize,"font":"$font"""")
            if (includeDefaults || height != defaults.height) append(""","height":$height""")
            if (includeDefaults || opacity != defaults.opacity) append(""","opacity":$opacity""")
            if (includeDefaults || blur != defaults.blur) append(""","blur":$blur""")
            if (includeDefaults || image.isNotEmpty()) append(""","image":"$image"""")
            if (includeDefaults || !agent) append(""","agent":$agent""")
            if (includeDefaults || !mic) append(""","mic":$mic""")
            if (includeDefaults || !eta) append(""","eta":$eta""")
            if (includeDefaults || animation != defaults.animation) append(""","animation":"$animation"""")
            if (includeDefaults || left.isNotEmpty()) buttons("left", left)
            if (includeDefaults || right.isNotEmpty()) buttons("right", right)
            append('}')
        }
        return source.takeIf { it.length <= MAX_LENGTH }.orEmpty()
    }

    private fun StringBuilder.buttons(key: String, buttons: List<BarButton>) {
        append(""","$key":[""")
        buttons.forEachIndexed { index, button ->
            if (index > 0) append(',')
            with(button) {
                append("""{"icon":"$icon","tap":"$tap","hold":"$hold","size":$size}""")
            }
        }
        append(']')
    }

    private fun valid(): Boolean {
        if (height !in 48..88 || opacity !in 0..100 || blur !in 0..24) return false
        if (borderWidth !in 0..3 || radius !in 0..32 || fontSize !in 12..22) return false
        if (font !in fonts || animation !in animations || (image.isNotEmpty() && !isImageId(image))) return false
        if (left.size + right.size > MAX_BUTTONS || !left.all(::validButton) || !right.all(::validButton)) return false
        if (!listOf(background, color, muted, accent, border).all(rgb::matches)) return false
        val base = luminance(background) + 0.05f
        fun readable(text: String, minimum: Float): Boolean {
            val ink = luminance(text) + 0.05f
            return maxOf(base, ink) >= minimum * minOf(base, ink)
        }
        return readable(color, 4.5f) && readable(muted, 3f) && readable(accent, 3f)
    }

    companion object {
        const val MAX_BUTTONS = 6
        private const val MAX_LENGTH = 4096
        private val defaults = BarDesign()
        private val fonts = setOf("sans", "mono", "serif")
        private val animations = setOf("none", "fade", "scale")
        val builtIns = setOf("eta", "search", "voice", "drawer", "settings", "terminal")
        val icons = builtIns + setOf("star", "camera", "heart")
        private val rgb = Regex("#[a-fA-F0-9]{6}")
        private val packagePart = Regex("[a-zA-Z][a-zA-Z0-9_]*")
        private val classPart = Regex("[a-zA-Z_$][a-zA-Z0-9_$]*")
        private val imageId = Regex("[a-f0-9]{64}")

        fun isImageId(id: String) = imageId.matches(id)

        private fun luminance(rgb: String): Float {
            fun linear(start: Int): Double {
                val value = (rgb.substring(start, start + 2).toInt(16) / 255f).toDouble()
                return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
            }
            return (0.2126 * linear(1) + 0.7152 * linear(3) + 0.0722 * linear(5)).toFloat()
        }

        private fun validApp(ref: String): Boolean {
            if (!ref.startsWith("app:")) return false
            val key = ref.removePrefix("app:")
            val pkg = key.substringBefore('/')
            if (pkg != "android" && ('.' !in pkg || !pkg.split('.').all(packagePart::matches))) return false
            if ('/' !in key) return true
            val activity = key.substringAfter('/')
            if ('@' in activity) {
                val serial = activity.substringAfter('@')
                if (serial.toLongOrNull()?.takeIf { it >= 0 }?.toString() != serial) return false
            }
            return activity.substringBefore('@').removePrefix(".").split('.').all(classPart::matches)
        }

        private fun validButton(button: BarButton): Boolean {
            fun action(ref: String) = ref == "none" || ref in builtIns || validApp(ref)
            val icon = button.icon
            return button.size in 16..40 && action(button.tap) && action(button.hold) &&
                (icon in icons || validApp(icon) || (icon.startsWith("image:") && isImageId(icon.removePrefix("image:"))))
        }

        fun parse(source: String): BarDesign? {
            if (source.length !in 2..MAX_LENGTH) return null
            return try {
                Reader(source).design().takeIf { it.encode().isNotEmpty() }
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

private class Reader(private val source: String) {
    private var position = 0

    fun design(): BarDesign {
        var style = BarDesign()
        val keys = fields { key ->
            style = when (key) {
                "background" -> style.copy(background = string())
                "color" -> style.copy(color = string())
                "muted" -> style.copy(muted = string())
                "accent" -> style.copy(accent = string())
                "border" -> style.copy(border = string())
                "borderWidth" -> style.copy(borderWidth = number())
                "radius" -> style.copy(radius = number())
                "fontSize" -> style.copy(fontSize = number())
                "font" -> style.copy(font = string())
                "height" -> style.copy(height = number())
                "opacity" -> style.copy(opacity = number())
                "blur" -> style.copy(blur = number())
                "image" -> style.copy(image = string())
                "agent" -> style.copy(agent = boolean())
                "mic" -> style.copy(mic = boolean())
                "eta" -> style.copy(eta = boolean())
                "animation" -> style.copy(animation = string())
                "left" -> style.copy(left = buttons())
                "right" -> style.copy(right = buttons())
                else -> throw IllegalArgumentException()
            }
        }
        skip()
        require(position == source.length && keys.containsAll(required))
        require(keys.size > required.size || source.length <= 1024)
        return style
    }

    private fun buttons(): List<BarButton> = buildList {
        require(take('['))
        if (take(']')) return@buildList
        do {
            require(size < BarDesign.MAX_BUTTONS)
            var icon: String? = null
            var tap: String? = null
            var hold = "none"
            var size = 24
            fields { key ->
                when (key) {
                    "icon" -> icon = string()
                    "tap" -> tap = string()
                    "hold" -> hold = string()
                    "size" -> size = number()
                    else -> throw IllegalArgumentException()
                }
            }
            add(BarButton(requireNotNull(icon), requireNotNull(tap), hold, size))
        } while (take(','))
        require(take(']'))
    }

    private fun fields(read: (String) -> Unit): Set<String> {
        require(take('{'))
        val keys = mutableSetOf<String>()
        do {
            val key = string()
            require(keys.add(key) && take(':'))
            read(key)
        } while (take(','))
        require(take('}'))
        return keys
    }

    private fun string(): String {
        require(take('"'))
        val start = position
        while (position < source.length && source[position] != '"') position++
        require(position < source.length)
        return source.substring(start, position++).replace("\\/", "/")
    }

    private fun number(): Int {
        skip()
        val start = position
        while (position < source.length && source[position] in '0'..'9') position++
        require(position > start && (position == start + 1 || source[start] != '0'))
        return source.substring(start, position).toInt()
    }

    private fun boolean(): Boolean {
        skip()
        val value = source.startsWith("true", position)
        require(value || source.startsWith("false", position))
        position += if (value) 4 else 5
        return value
    }

    private fun take(token: Char): Boolean {
        skip()
        if (source.getOrNull(position) != token) return false
        position++
        return true
    }

    private fun skip() {
        while (position < source.length && source[position] in " \t\r\n") position++
    }

    private companion object {
        val required = setOf("background", "color", "muted", "accent", "border", "borderWidth", "radius", "fontSize", "font")
    }
}
