package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml

enum class HyprTheme(val accent: Int, val background: Int, val inactive: Int) {
    Monochrome(0xfff0f0f0.toInt(), 0xff191919.toInt(), 0xff505050.toInt()),
    Catppuccin(0xffcba6f7.toInt(), 0xff1e1e2e.toInt(), 0xff585b70.toInt()),
    Tokyo(0xff7aa2f7.toInt(), 0xff1a1b26.toInt(), 0xff414868.toInt()),
    Gruvbox(0xfffabd2f.toInt(), 0xff282828.toInt(), 0xff665c54.toInt()),
    Oled(0xff73e4ce.toInt(), 0xff000000.toInt(), 0xff282828.toInt()),
    ;

    fun apply(style: HyprStyle) = style.copy(accent = accent, background = background, inactive = inactive)
}

data class HyprPresets(
    val styles: Map<String, HyprStyle> = emptyMap(),
    val layouts: Map<String, HyprArrangement> = emptyMap(),
) {
    fun encode(): String = Toml.write(
        mapOf(
            "styles" to styles.map { (name, style) -> mapOf("name" to name, "value" to style.encode()) },
            "layouts" to layouts.map { (name, layout) -> mapOf("name" to name, "value" to layout.encode()) },
        ),
    )

    companion object {
        fun decode(raw: String): HyprPresets {
            val t = try {
                Toml.parse(raw)
            } catch (_: Toml.Error) {
                return HyprPresets()
            }
            fun <T> collect(key: String, read: (Map<*, *>) -> T): Map<String, T> = buildMap {
                for (entry in t[key] as? List<*> ?: return@buildMap) {
                    if (entry !is Map<*, *>) continue
                    val name = entry["name"] as? String ?: continue
                    val data = entry["value"] as? Map<*, *> ?: continue
                    if (name.isNotBlank()) put(name, read(data))
                }
            }
            return HyprPresets(collect("styles", HyprStyle::decode), collect("layouts", HyprArrangement::decode))
        }
    }
}
