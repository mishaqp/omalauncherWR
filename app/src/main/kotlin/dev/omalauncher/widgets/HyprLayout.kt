package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml

enum class HyprWindow { Terminal, Files, Music }

enum class TileMode { Master, Dwindle, Grid }

data class HyprLayout(
    val id: String = java.util.UUID.randomUUID().toString(),
    val enabled: Boolean = true,
    val style: HyprStyle = HyprStyle(),
    val order: List<HyprWindow> = HyprWindow.entries,
    val hidden: Set<HyprWindow> = emptySet(),
    val primary: Float = .49f,
    val secondary: Float = .51f,
    val focus: HyprWindow? = HyprWindow.Terminal,
    val zoom: HyprWindow? = null,
    val mode: TileMode = TileMode.Master,
) {
    val visible get() = order.filterNot { it in hidden }

    internal fun hide(kind: HyprWindow): HyprLayout {
        val next = hidden + kind
        return copy(
            hidden = next,
            focus = focus?.takeUnless { it in next } ?: order.firstOrNull { it !in next },
            zoom = zoom?.takeUnless { it in next },
        )
    }

    internal fun show(kind: HyprWindow) = copy(
        hidden = hidden - kind, focus = kind, zoom = zoom?.takeIf { it == kind },
    )

    internal fun toggle(kind: HyprWindow) = show(kind).copy(zoom = if (zoom == kind) null else kind)

    internal fun swap(a: HyprWindow, b: HyprWindow) = copy(
        order = order.map { when (it) { a -> b; b -> a; else -> it } },
        zoom = null,
    )

    internal fun encode() = HyprArrangement.from(this).encode().apply {
        put("id", id)
        put("enabled", enabled)
        put("style", style.encode())
    }

    internal companion object {
        fun cache(scenes: Map<Int, HyprLayout>): String =
            Toml.write(scenes.mapKeys { "p${it.key}" }.mapValues { it.value.encode() })

        fun restore(saved: String): Map<Int, HyprLayout> =
            runCatching {
                Toml.parse(saved).mapNotNull { (key, value) ->
                    val page = key.removePrefix("p").toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                    page to decode(value)
                }.toMap()
            }.getOrDefault(emptyMap())

        fun decode(raw: Any?): HyprLayout {
            val t = raw as? Map<*, *> ?: return HyprLayout()
            return HyprLayout(
                id = (t["id"] as? String)?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,80}")) } ?: java.util.UUID.randomUUID().toString(),
                enabled = t["enabled"] as? Boolean ?: true,
                style = HyprStyle.decode(t["style"]),
            ).let { HyprArrangement.decode(t).apply(it) }
        }
    }
}

data class HyprArrangement(
    val mode: TileMode,
    val order: List<HyprWindow>,
    val hidden: Set<HyprWindow>,
    val primary: Float,
    val secondary: Float,
    val focus: HyprWindow?,
    val zoom: HyprWindow?,
) {
    fun apply(scene: HyprLayout) = scene.copy(
        mode = mode, order = order, hidden = hidden, primary = primary, secondary = secondary, focus = focus, zoom = zoom,
    )

    internal fun encode() = linkedMapOf<String, Any>(
        "mode" to mode.name,
        "order" to order.map { it.name },
        "hidden" to order.filter { it in hidden }.map { it.name },
        "primary" to primary.toDouble(),
        "secondary" to secondary.toDouble(),
    ).apply {
        focus?.let { put("focus", it.name) }
        zoom?.let { put("zoom", it.name) }
    }

    companion object {
        fun from(scene: HyprLayout) = HyprArrangement(
            scene.mode, scene.order, scene.hidden, scene.primary, scene.secondary, scene.focus, scene.zoom,
        )

        internal fun decode(t: Map<*, *>): HyprArrangement {
            fun kind(value: Any?) = HyprWindow.entries.firstOrNull { it.name == value }
            fun list(key: String) = (t[key] as? List<*>)?.mapNotNull(::kind)?.distinct()
            fun fraction(key: String, fallback: Float) = (t[key] as? Number)?.toFloat()?.takeIf { it in .1f.. .9f } ?: fallback
            val order = list("order")?.takeIf { it.size == HyprWindow.entries.size } ?: HyprWindow.entries
            val hidden = list("hidden").orEmpty().toSet()
            val zoom = kind(t["zoom"])?.takeUnless { it in hidden }
            val focus = zoom ?: kind(t["focus"])?.takeUnless { it in hidden } ?: order.firstOrNull { it !in hidden }
            return HyprArrangement(
                mode = TileMode.entries.firstOrNull { it.name == t["mode"] } ?: TileMode.Master,
                order = order,
                hidden = hidden,
                primary = fraction("primary", .49f),
                secondary = fraction("secondary", .51f),
                focus = focus,
                zoom = zoom,
            )
        }
    }
}
