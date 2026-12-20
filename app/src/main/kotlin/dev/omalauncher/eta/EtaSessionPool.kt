package dev.omalauncher.eta

internal class EtaSessionPool<K, V : Any>(
    private val capacity: Int,
    private val canEvict: (V) -> Boolean,
    private val onEvict: (V) -> Unit,
) {
    private val slots = LinkedHashMap<K, V>(16, .75f, true)

    fun peek(key: K): V? = slots.entries.firstOrNull { it.key == key }?.value

    fun forEach(visit: (K, V) -> Unit) {
        for ((key, slot) in slots) visit(key, slot)
    }

    fun get(key: K, create: () -> V): V {
        val selected = slots[key] ?: create().also { slots[key] = it }
        while (slots.size > capacity) {
            val idle = slots.entries.firstOrNull { it.key != key && canEvict(it.value) } ?: break
            val old = slots.remove(idle.key) ?: continue
            onEvict(old)
        }
        return selected
    }
}
