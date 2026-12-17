package dev.omalauncher.widgets.runtime

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

internal class DirectoryWatches(
    private val open: (File, (Int, String) -> Unit) -> AutoCloseable,
) {
    private class Watch(
        val subscribers: CopyOnWriteArrayList<(Int, String) -> Unit>,
        val handle: AutoCloseable,
    )

    private val watches = HashMap<File, Watch>()

    fun observe(
        dir: File,
        mask: Int,
        onEvent: (String) -> Unit,
    ): AutoCloseable {
        val key = dir.absoluteFile.normalize()
        val subscriber = { event: Int, name: String -> if (event and mask != 0) onEvent(name) }
        val watch = synchronized(watches) {
            watches[key]?.also { it.subscribers.add(subscriber) } ?: run {
                val subscribers = CopyOnWriteArrayList(listOf(subscriber))
                val handle = open(key) { event, name -> subscribers.forEach { it(event, name) } }
                Watch(subscribers, handle).also { watches[key] = it }
            }
        }
        return AutoCloseable {
            synchronized(watches) {
                if (watch.subscribers.remove(subscriber) && watch.subscribers.isEmpty()) {
                    watches.remove(key)
                    watch.handle.close()
                }
            }
        }
    }
}
