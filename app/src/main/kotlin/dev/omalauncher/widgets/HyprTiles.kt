package dev.omalauncher.widgets

import java.util.UUID

enum class TileContent { Terminal, Files, Music, Android, Linux, Web, Owl, OwlApp, Shortcut, Folder, Agent }

enum class TileClose { Hide, Remove }

private fun Float.unit(min: Float = 0f, max: Float = 1f) = if (isFinite()) coerceIn(min, max) else min

data class FloatRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun bounded(): FloatRect {
        val w = width.unit(.1f)
        val h = height.unit(.1f)
        return FloatRect(x.unit(max = 1f - w), y.unit(max = 1f - h), w, h)
    }

    internal fun encode() = listOf(x, y, width, height)

    companion object {
        internal fun decode(raw: Any?): FloatRect? {
            if (raw !is List<*> || raw.size != 4) return null
            val v = raw.map { (it as? Number)?.toFloat()?.takeIf(Float::isFinite) ?: return null }
            return FloatRect(v[0], v[1], v[2], v[3]).bounded()
        }
    }
}

data class DeskIcon(val component: String, val x: Float, val y: Float) {
    internal fun encode() = mapOf("component" to component, "x" to x.unit(), "y" to y.unit())

    companion object {
        internal fun decode(raw: Any?): DeskIcon? {
            if (raw !is Map<*, *>) return null
            val name = raw["component"] as? String ?: return null
            if (name.isBlank()) return null
            val x = raw["x"] as? Number ?: return null
            val y = raw["y"] as? Number ?: return null
            return DeskIcon(name, x.toFloat().unit(), y.toFloat().unit())
        }
    }
}

data class TileSpec(
    val content: TileContent,
    val value: String = "",
    val close: TileClose = TileClose.Hide,
    val floating: FloatRect? = null,
    val uid: String = UUID.randomUUID().toString(),
) {
    internal val sessionKey get() = uid.removePrefix("legacy-${content.name}-")

    internal fun encode() = linkedMapOf(
        "content" to content.name,
        "uid" to uid,
        "close" to close.name,
    ).apply {
        if (value.isNotEmpty()) put("value", value)
    }

    companion object {
        internal fun legacy(page: String, slot: HyprWindow): TileSpec {
            val content = when (slot) {
                HyprWindow.Terminal -> TileContent.Terminal
                HyprWindow.Files -> TileContent.Files
                HyprWindow.Music -> TileContent.Music
                else -> TileContent.Android
            }
            return TileSpec(content, uid = "legacy-${slot.name}-$page")
        }

        internal fun decode(raw: Any?): TileSpec? {
            if (raw !is Map<*, *>) return null
            val content = TileContent.entries.firstOrNull { it.name == raw["content"] } ?: return null
            val uid = (raw["uid"] as? String)?.takeIf { id ->
                id.removePrefix("legacy-${content.name}-").matches(desktopId)
            } ?: UUID.randomUUID().toString()
            return TileSpec(
                content = content,
                value = raw["value"] as? String ?: "",
                close = TileClose.entries.firstOrNull { it.name == raw["close"] } ?: TileClose.Hide,
                uid = uid,
            )
        }
    }
}

internal val desktopId = Regex("[a-zA-Z0-9_-]{1,80}")
