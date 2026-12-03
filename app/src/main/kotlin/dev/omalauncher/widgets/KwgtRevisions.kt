package dev.omalauncher.widgets

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal class KwgtRevisions(private val directory: File) {
    private data class Pending(val previous: String, val next: String, val title: String, val fetched: Boolean, val bootCount: Int?)

    fun stage(previous: File, next: File, title: String, bootCount: Int? = null) = synchronized(lock) {
        val id = checkNotNull(kwgtArchiveOwner(next.name))
        check(kwgtArchiveOwner(previous.name) == id && previous != next)
        check(!record(id).exists())
        save(id, Pending(previous.name, next.name, title, false, bootCount))
    }

    fun <T> read(name: String, closeOnError: (T) -> Unit = {}, open: (File) -> T): T? = synchronized(lock) {
        val id = kwgtArchiveOwner(name) ?: return@synchronized null
        val file = File(directory, name).takeIf(File::isFile) ?: return@synchronized null
        val pending = load(id)
        val handle = open(file)
        try {
            if (pending?.next == name && !pending.fetched) save(id, pending.copy(fetched = true))
            handle
        } catch (e: Exception) {
            runCatching { closeOnError(handle) }
            throw e
        }
    }

    fun reconcile(id: Int, status: KwgtWidgetState?, retireUnfetched: Boolean, bootCount: Int? = null): Boolean = synchronized(lock) {
        val pending = load(id) ?: return@synchronized true
        when {
            status?.matches(pending.title) == true -> remove(File(directory, pending.previous))
            retireUnfetched && !pending.fetched -> remove(File(directory, pending.next))
            bootCount != null && pending.bootCount != null && bootCount > pending.bootCount && status?.configured == true &&
                status.matches(KwgtDraft.archiveTitle(File(directory, pending.previous))) -> remove(File(directory, pending.next))
            else -> return@synchronized false
        }
        remove(record(id))
        true
    }

    fun forget(id: Int) = synchronized(lock) {
        directory.listFiles().orEmpty().filter { owner(it) == id }.forEach { it.delete() }
    }

    fun prune(used: Set<Int>, cutoff: Long) = synchronized(lock) {
        for (file in directory.listFiles().orEmpty()) {
            val id = owner(file) ?: continue
            if (id !in used && file.lastModified() < cutoff) file.delete()
        }
    }

    private fun load(id: Int): Pending? {
        val record = record(id)
        if (!record.exists()) return null
        val data = Versioned.readFile(record, 1) ?: throw IOException("unreadable pending KWGT revision")
        val previous = data.getString("previous")
        val next = data.getString("next")
        if (kwgtArchiveOwner(previous) != id || kwgtArchiveOwner(next) != id) throw IOException("invalid pending KWGT revision")
        return Pending(previous, next, data.getString("title"), data.getBoolean("fetched"), data.optInt("boot", -1).takeIf { it >= 0 })
    }

    private fun save(id: Int, pending: Pending) = Versioned.writeFile(record(id), 1, JSONObject()
        .put("previous", pending.previous).put("next", pending.next).put("title", pending.title).put("fetched", pending.fetched).put("boot", pending.bootCount))

    private fun remove(file: File) {
        if (file.exists() && !file.delete()) throw IOException("could not retire the previous KWGT archive")
    }

    private fun record(id: Int) = File(directory, "$id.pending.json")

    private fun owner(file: File): Int? {
        val name = file.name
        return kwgtArchiveOwner(name.removePrefix(".").removeSuffix(".tmp"))
            ?: name.takeIf { it.endsWith(".pending.json") }?.removeSuffix(".pending.json")?.toIntOrNull()
    }

    private companion object {
        val lock = Any()
    }
}
