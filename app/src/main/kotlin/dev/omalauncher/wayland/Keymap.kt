package dev.omalauncher.wayland

import java.io.File

internal const val IME_KEYMAP_GROUP = 1

/** Chromium 138 drops evdev keys with no DomCode. A second XKB group keeps the primary symbols of standard keys. */
class Keymap(
    private val base: String,
    private val dir: File,
) {
    private data class Slot(val code: Int, val name: String)

    private val symbolsStart = base.indexOf("xkb_symbols").also { require(it >= 0) }
    private val symbolsEnd = base.indexOf("\n};", symbolsStart).also { require(it > symbolsStart) }
    private val slots =
        KEYCODE.findAll(base.substring(0, symbolsStart))
            .map { Slot(it.groupValues[2].toInt() - 8, it.groupValues[1]) }
            .filter { it.code in IME_CODES }
            .distinctBy { it.code }
            .sortedBy { it.code }
            .toList()

    private val bound = LinkedHashMap<Int, Slot>(slots.size, 0.75f, true)

    private var generation = 0

    init {
        dir.deleteRecursively()
        dir.mkdirs()
    }

    /** Clients parse the keymap as a C string. */
    var file: File = write(base)
        private set

    fun slotFor(
        codePoint: Int,
        held: Set<Int> = emptySet(),
    ): Pair<Int, Boolean>? {
        bound[codePoint]?.takeUnless { it.code in held }?.let { return it.code to false }
        val slot =
            slots.firstOrNull { it.code !in held && it !in bound.values }
                ?: bound.values.firstOrNull { it.code !in held }
                ?: return null
        bound.values.remove(slot)
        bound[codePoint] = slot
        file = write(render())
        return slot.code to true
    }

    private fun render() =
        buildString {
            append(base, 0, symbolsEnd)
            val group = "Group${IME_KEYMAP_GROUP + 1}"
            for ((cp, slot) in bound) {
                append("\n\toverride key <${slot.name}> { type[$group] = \"ONE_LEVEL\", symbols[$group] = [ U${"%04X".format(cp)} ] };")
            }
            append(base, symbolsEnd, base.length)
        }

    private fun write(text: String): File {
        val f = File(dir, "keymap-${generation++}.xkb")
        f.writeBytes(text.toByteArray() + 0)
        File(dir, "keymap-${generation - 2}.xkb").delete()
        return f
    }

    private companion object {
        val KEYCODE = Regex("""<([A-Za-z0-9_]+)>\s*=\s*(\d+);""")
        val IME_CODES = (2..13) + (16..27) + (30..37)
    }
}
