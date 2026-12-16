package dev.omalauncher.widgets

internal sealed interface DockNode {
    data class Leaf(val slot: HyprWindow) : DockNode
    data class Split(
        val horizontal: Boolean,
        val first: DockNode,
        val second: DockNode,
        val ratio: Float = .5f,
        val index: Int = -1,
    ) : DockNode

    fun keep(slots: Collection<HyprWindow>): DockNode? = when (this) {
        is Leaf -> takeIf { slot in slots }
        is Split -> {
            val a = first.keep(slots)
            val b = second.keep(slots)
            when {
                a == null -> b
                b == null -> a
                a === first && b === second -> this
                else -> copy(first = a, second = b)
            }
        }
    }

    fun arrange(scene: HyprLayout): HyprLayout {
        if (this is Leaf) return scene.copy(docking = "")
        val path = StringBuilder()
        val ratios = ArrayList<Float>(5)
        val slots = ArrayList<HyprWindow>(6)
        fun append(node: DockNode) {
            when (node) {
                is Leaf -> {
                    slots += node.slot
                    path.append(node.slot.ordinal)
                }
                is Split -> {
                    path.append(if (node.horizontal) 'h' else 'v')
                    ratios += node.ratio.coerceIn(.1f, .9f)
                    append(node.first)
                    append(node.second)
                }
            }
        }
        append(this)
        val placed = slots.iterator()
        return scene.copy(
            docking = path.toString(),
            order = scene.order.map { if (it in slots) placed.next() else it },
            primary = ratios.first(),
            secondary = ratios.getOrElse(1) { scene.secondary },
            splits = ratios.drop(2),
        )
    }

    companion object {
        fun read(code: String, scene: HyprLayout? = null): DockNode? {
            if (code.length !in 3..(2 * HyprWindow.entries.size - 1)) return null
            var head = 0
            var index = 0
            var seen = 0
            fun item(): DockNode? {
                val key = code.getOrNull(head++) ?: return null
                if (key == 'v' || key == 'h') {
                    val cut = index++
                    val a = item() ?: return null
                    val b = item() ?: return null
                    return Split(key == 'h', a, b, scene?.ratioAt(cut) ?: .5f, cut)
                }
                val id = key - '0'
                val slot = HyprWindow.entries.getOrNull(id) ?: return null
                val mask = 1 shl id
                if (seen and mask != 0) return null
                seen = seen or mask
                return Leaf(slot)
            }
            return item()?.takeIf { head == code.length }
        }
    }
}

internal fun HyprLayout.ratioAt(index: Int) = when (index) {
    0 -> primary
    1 -> secondary
    else -> splits.getOrElse(index - 2) { .5f }
}
