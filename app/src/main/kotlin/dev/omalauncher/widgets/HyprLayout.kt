package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import java.util.UUID

enum class HyprWindow { Terminal, Files, Music, Extra1, Extra2, Extra3 }

enum class TileMode { Master, Dwindle, Grid }

private val originalWindows = listOf(HyprWindow.Terminal, HyprWindow.Files, HyprWindow.Music)

private fun MutableMap<HyprWindow, TileSpec>.assign(page: String, slot: HyprWindow, tile: TileSpec) {
    if (tile == TileSpec.legacy(page, slot)) remove(slot) else put(slot, tile)
}

data class HyprLayout(
    val id: String = UUID.randomUUID().toString(),
    val enabled: Boolean = true,
    val style: HyprStyle = HyprStyle(),
    val order: List<HyprWindow> = originalWindows,
    val hidden: Set<HyprWindow> = emptySet(),
    val primary: Float = .49f,
    val secondary: Float = .51f,
    val focus: HyprWindow? = HyprWindow.Terminal,
    val zoom: HyprWindow? = null,
    val mode: TileMode = TileMode.Master,
    val tiles: Map<HyprWindow, TileSpec> = emptyMap(),
    val splits: List<Float> = emptyList(),
    val icons: List<DeskIcon> = emptyList(),
    val dock: Boolean = false,
    val barVisible: Boolean = true,
    val dockApps: List<String> = emptyList(),
    val docking: String = "",
) {
    val visible get() = order.filterNot { it in hidden }

    fun spec(slot: HyprWindow) = tiles[slot] ?: TileSpec.legacy(id, slot)

    fun sessionKey(slot: HyprWindow) = spec(slot).sessionKey

    private fun conflicts(tile: TileSpec, except: HyprWindow? = null) =
        order.any { slot ->
            val current = spec(slot)
            slot != except && (current.uid == tile.uid || current.content == tile.content && current.sessionKey == tile.sessionKey)
        }

    fun add(tile: TileSpec): HyprLayout? {
        val slot = originalWindows.firstOrNull { it.name == tile.content.name && it !in order }
            ?: HyprWindow.entries.firstOrNull { it !in order } ?: return null
        val unique = if (conflicts(tile)) tile.copy(uid = UUID.randomUUID().toString()) else tile
        return copy(order = order + slot, tiles = tiles.toMutableMap().apply { assign(id, slot, unique) },
            focus = slot, zoom = null).joinDocking(slot)
    }

    fun remove(slot: HyprWindow): HyprLayout {
        if (slot !in order) return this
        val next = hide(slot).copy(order = order - slot, hidden = hidden - slot, tiles = tiles - slot)
        if (docking.isEmpty()) return next
        return DockNode.read(docking, this)?.keep(next.order)?.arrange(next) ?: next.copy(docking = "")
    }

    fun edit(slot: HyprWindow, tile: TileSpec): HyprLayout {
        if (slot !in order || conflicts(tile, slot) || tile == spec(slot)) return this
        val next = copy(tiles = tiles.toMutableMap().apply { assign(id, slot, tile) })
        return if (tile.floating == null && spec(slot).floating != null) next.joinDocking(slot) else next
    }

    fun transfer(slot: HyprWindow, target: HyprLayout): Pair<HyprLayout, HyprLayout>? {
        if (id == target.id || slot !in order || !target.enabled || target.conflicts(spec(slot))) return null
        val placed = target.add(spec(slot)) ?: return null
        return remove(slot) to placed
    }

    internal fun hide(kind: HyprWindow): HyprLayout {
        if (kind !in order) return this
        val next = hidden + kind
        return copy(
            hidden = next,
            focus = focus?.takeUnless { it in next } ?: order.firstOrNull { it !in next },
            zoom = zoom?.takeUnless { it in next },
        )
    }

    internal fun show(kind: HyprWindow): HyprLayout {
        if (kind !in order) return this
        val next = copy(hidden = hidden - kind, focus = kind, zoom = zoom?.takeIf { it == kind })
        return if (kind in hidden) next.joinDocking(kind) else next
    }

    internal fun toggle(kind: HyprWindow) = if (kind !in order) this else show(kind).copy(zoom = if (zoom == kind) null else kind)

    internal fun reorder(next: List<HyprWindow>): HyprLayout {
        if (next == order) return this
        if (docking.isEmpty()) return copy(order = next)
        val participating = next.filter { it.ordinal.digitToChar() in docking }
        val slots = participating.iterator()
        val path = buildString {
            for (key in docking) {
                if (key == 'h' || key == 'v') append(key) else append(slots.next().ordinal)
            }
        }
        return copy(order = next, docking = path)
    }

    internal fun swap(a: HyprWindow, b: HyprWindow) = if (a !in order || b !in order) this else
        reorder(order.map { when (it) { a -> b; b -> a; else -> it } }).copy(zoom = null)

    internal fun encode() = HyprArrangement.from(this).encode().apply {
        put("id", id)
        put("enabled", enabled)
        put("style", style.encode())
        if (tiles.isNotEmpty()) put("contents", tiles.entries.associate { it.key.name to it.value.encode() })
        if (icons.isNotEmpty()) put("icons", icons.map { it.encode() })
        if (dock) put("dock", true)
        if (!barVisible) put("bar-visible", false)
        if (dockApps.isNotEmpty()) put("dock-apps", dockApps)
    }

    internal companion object {
        fun empty() = HyprLayout(order = emptyList(), focus = null)

        fun cache(scenes: Map<Int, HyprLayout>): String =
            Toml.write(scenes.mapKeys { "p${it.key}" }.mapValues { it.value.encode() })

        fun restore(saved: String): Map<Int, HyprLayout> = HyprPages().restore(saved)

        fun decode(raw: Any?): HyprLayout = HyprPages().read(raw)
    }
}

internal class HyprPages {
    private val ids = HashSet<String>()
    private val windowIds = HashSet<String>()
    private val sessions = HashSet<Pair<TileContent, String>>()

    fun restore(saved: String): Map<Int, HyprLayout> =
        runCatching {
            Toml.parse(saved).mapNotNull { (key, value) ->
                val page = key.removePrefix("p").toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                page to read(value)
            }.toMap()
        }.getOrDefault(emptyMap())

    fun read(raw: Any?): HyprLayout {
        val t = raw as? Map<*, *> ?: emptyMap<Any, Any>()
        val id = (t["id"] as? String)?.takeIf { it.matches(desktopId) && ids.add(it) }
            ?: UUID.randomUUID().toString().also(ids::add)
        val layout = HyprArrangement.decode(t)
        val contents = t["contents"] as? Map<*, *>
        val slots = buildMap {
            for (slot in layout.order) {
                val fallback = TileSpec.legacy(id, slot)
                var spec = TileSpec.decode(contents?.get(slot.name)) ?: fallback
                if (!windowIds.add(spec.uid) || !sessions.add(spec.content to spec.sessionKey)) {
                    spec = spec.copy(uid = UUID.randomUUID().toString())
                    windowIds.add(spec.uid)
                    sessions.add(spec.content to spec.sessionKey)
                }
                if (spec != fallback) put(slot, spec)
            }
        }
        return layout.apply(
            HyprLayout(
                id = id,
                enabled = t["enabled"] as? Boolean ?: true,
                style = HyprStyle.decode(t["style"]),
                order = layout.order,
                tiles = slots,
                icons = (t["icons"] as? List<*>).orEmpty().asSequence().mapNotNull(DeskIcon::decode).distinctBy { it.component }.take(24).toList(),
                dock = t["dock"] as? Boolean ?: false,
                barVisible = t["bar-visible"] as? Boolean ?: true,
                dockApps = (t["dock-apps"] as? List<*>).orEmpty().asSequence().filterIsInstance<String>().filter { it.isNotBlank() }.distinct().take(6).toList(),
            ),
        )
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
    val splits: List<Float> = emptyList(),
    val floating: Map<HyprWindow, FloatRect> = emptyMap(),
    val docking: String = "",
) {
    fun apply(scene: HyprLayout): HyprLayout {
        val shared = order.filter { it in scene.order }
        val next = shared + scene.order.filterNot { it in shared }
        val parked = scene.hidden - shared.toSet() + hidden.filter { it in shared }
        val expanded = zoom?.takeIf { it in shared && it !in parked }
        val active = expanded ?: focus?.takeIf { it in shared && it !in parked }
            ?: scene.focus?.takeIf { it in next && it !in parked } ?: next.firstOrNull { it !in parked }
        val specs = scene.tiles.toMutableMap()
        for (slot in shared) {
            val current = scene.spec(slot)
            if (current.floating != floating[slot]) specs.assign(scene.id, slot, current.copy(floating = floating[slot]))
        }
        val applied = scene.copy(
            mode = mode, order = next, hidden = parked, primary = primary, secondary = secondary, focus = active,
            zoom = expanded, splits = splits, tiles = specs, docking = docking,
        )
        if (docking.isEmpty() || next.size == order.size && shared.size == order.size) return applied
        val pruned = DockNode.read(docking, applied)?.keep(next)?.arrange(applied) ?: return applied.copy(docking = "")
        return next.fold(pruned) { page, slot -> page.joinDocking(slot) }
    }

    internal fun encode() = linkedMapOf<String, Any>(
        "mode" to mode.name,
        "order" to order.map { it.name },
        "hidden" to order.filter { it in hidden }.map { it.name },
        "primary" to primary.toDouble(),
        "secondary" to secondary.toDouble(),
    ).apply {
        focus?.let { put("focus", it.name) }
        zoom?.let { put("zoom", it.name) }
        if (docking.isNotEmpty()) put("docking", docking)
        if (splits.isNotEmpty()) put("splits", splits.map { it.toDouble() })
        if (floating.isNotEmpty()) put("floating", floating.entries.associate { it.key.name to it.value.encode() })
    }

    companion object {
        fun from(scene: HyprLayout) = HyprArrangement(
            scene.mode, scene.order, scene.hidden, scene.primary, scene.secondary, scene.focus, scene.zoom,
            scene.splits, scene.order.mapNotNull { slot -> scene.spec(slot).floating?.let { slot to it } }.toMap(), scene.docking,
        )

        internal fun decode(t: Map<*, *>): HyprArrangement {
            fun kind(value: Any?) = HyprWindow.entries.firstOrNull { it.name == value }
            fun fraction(n: Any?, fallback: Float) = (n as? Number)?.toFloat()?.takeIf { it in .1f.. .9f } ?: fallback
            val raw = t["order"] as? List<*>
            val order = raw?.takeIf { it.size <= HyprWindow.entries.size }?.mapNotNull(::kind)?.distinct()
                ?.takeIf { it.size == raw.size } ?: originalWindows
            val hidden = (t["hidden"] as? List<*>).orEmpty().mapNotNull(::kind).filter { it in order }.toSet()
            val zoom = kind(t["zoom"])?.takeIf { it in order && it !in hidden }
            val focus = zoom ?: kind(t["focus"])?.takeIf { it in order && it !in hidden } ?: order.firstOrNull { it !in hidden }
            val floats = t["floating"] as? Map<*, *>
            return HyprArrangement(
                mode = TileMode.entries.firstOrNull { it.name == t["mode"] } ?: TileMode.Master,
                order = order,
                hidden = hidden,
                primary = fraction(t["primary"], .49f),
                secondary = fraction(t["secondary"], .51f),
                focus = focus,
                zoom = zoom,
                splits = (t["splits"] as? List<*>).orEmpty().take(3).map { fraction(it, .5f) },
                docking = (t["docking"] as? String)?.takeIf { path ->
                    DockNode.read(path) != null && path.all { it == 'h' || it == 'v' || HyprWindow.entries[it - '0'] in order }
                }.orEmpty(),
                floating = order.mapNotNull { slot -> FloatRect.decode(floats?.get(slot.name))?.let { slot to it } }.toMap(),
            )
        }
    }
}
