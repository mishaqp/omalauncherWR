package dev.omalauncher.ui.home

internal const val MAX_DOCK_ITEMS = 8
internal const val MAX_FOLDER_APPS = 48
internal const val MAX_DOCK_TITLE = 40

internal data class DockItem(val title: String, val keys: List<String>) {
    val folder get() = title.isNotEmpty()
}

internal data class DockLayout(val enabled: Boolean = false, val items: List<DockItem> = emptyList()) {
    val active get() = enabled && items.isNotEmpty()

    operator fun contains(key: String) = items.any { key in it.keys }

    fun add(key: String) = append("", key)

    fun addFolder(title: String, key: String): DockLayout {
        val name = title.trim()
        return if (validTitle(name)) append(name, key) else this
    }

    private fun append(title: String, key: String): DockLayout {
        if (items.size >= MAX_DOCK_ITEMS || !validKey(key) || key in this) return this
        return copy(items = items + DockItem(title, listOf(key)))
    }

    fun move(from: Int, to: Int): DockLayout {
        if (from !in items.indices || to !in items.indices || from == to) return this
        return copy(items = items.moved(from, to))
    }

    fun remove(index: Int): DockLayout {
        if (index !in items.indices) return this
        return copy(items = items.toMutableList().apply { removeAt(index) })
    }

    fun addToFolder(index: Int, key: String): DockLayout {
        val item = folderAt(index) ?: return this
        if (item.keys.size >= MAX_FOLDER_APPS || !validKey(key) || key in this) return this
        return replace(index, item.copy(keys = item.keys + key))
    }

    fun moveInFolder(index: Int, from: Int, to: Int): DockLayout {
        val item = folderAt(index) ?: return this
        if (from !in item.keys.indices || to !in item.keys.indices || from == to) return this
        return replace(index, item.copy(keys = item.keys.moved(from, to)))
    }

    fun transfer(key: String, destination: Int?): DockLayout {
        val source = items.indices.singleOrNull { key in items[it].keys } ?: return this
        val origin = items[source]
        if (source == destination || origin.keys.count { it == key } != 1) return this
        val next = if (destination == null) {
            if (!origin.folder) return this
            val shortcut = DockItem("", listOf(key))
            if (origin.keys.size == 1) return replace(source, shortcut)
            if (items.size >= MAX_DOCK_ITEMS) return this
            copy(items = items + shortcut)
        } else {
            val target = folderAt(destination) ?: return this
            if (target.keys.size >= MAX_FOLDER_APPS) return this
            replace(destination, target.copy(keys = target.keys + key))
        }
        return if (origin.folder) next.removeFromFolder(source, origin.keys.indexOf(key)) else next.remove(source)
    }

    fun removeFromFolder(index: Int, at: Int): DockLayout {
        val item = folderAt(index) ?: return this
        if (at !in item.keys.indices) return this
        if (item.keys.size == 1) return remove(index)
        return replace(index, item.copy(keys = item.keys.toMutableList().apply { removeAt(at) }))
    }

    fun rename(index: Int, title: String): DockLayout {
        val item = folderAt(index) ?: return this
        val name = title.trim()
        if (!validTitle(name) || name == item.title) return this
        return replace(index, item.copy(title = name))
    }

    private fun folderAt(index: Int) = items.getOrNull(index)?.takeIf { it.folder }

    private fun replace(index: Int, item: DockItem) = copy(items = items.toMutableList().apply { set(index, item) })

    private fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }

    internal fun validate() {
        require(items.size <= MAX_DOCK_ITEMS)
        val seen = HashSet<String>()
        for (item in items) {
            if (item.folder) {
                require(validTitle(item.title) && item.keys.size in 1..MAX_FOLDER_APPS)
            } else {
                require(item.keys.size == 1)
            }
            for (key in item.keys) require(validKey(key) && seen.add(key))
        }
    }

    private fun validTitle(title: String) =
        title.length in 1..MAX_DOCK_TITLE && title == title.trim() && title.none { it.isISOControl() }

    private fun validKey(key: String) =
        key.length in 3..2048 && key[0] in "alos" && key[1] == ':' && key.substring(2).isNotBlank() && key.none { it.isISOControl() }
}
