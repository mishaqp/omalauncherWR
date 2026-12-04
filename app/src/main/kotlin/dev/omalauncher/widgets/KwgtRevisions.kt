package dev.omalauncher.widgets

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal class KwgtRevisions(private val directory: File) {
    private data class Pending(
        val previous: String, val next: String, val title: String, val fetched: Boolean, val bootCount: Int?,
        val probe: Boolean = false, val restoring: Boolean = false,
    )

    fun stage(previous: File, next: File, title: String, bootCount: Int? = null) = stage(previous, next, title, bootCount, probe = false)

    fun stageProbe(previous: File, next: File, title: String, bootCount: Int?) = stage(previous, next, title, bootCount, probe = true)

    private fun stage(previous: File, next: File, title: String, bootCount: Int?, probe: Boolean) = synchronized(lock) {
        val id = checkNotNull(kwgtArchiveOwner(next.name))
        check(kwgtArchiveOwner(previous.name) == id && previous != next)
        check(!record(id).exists())
        save(id, Pending(previous.name, next.name, title, false, bootCount, probe))
    }

    fun probeOriginal(id: Int): File? = synchronized(lock) {
        load(id)?.takeIf { it.probe }?.let { File(directory, it.previous) }
    }

    fun hasProbe(id: Int): Boolean = probeOriginal(id) != null

    fun probeIds(): List<Int> = synchronized(lock) {
        directory.listFiles().orEmpty().mapNotNull { file ->
            file.name.takeIf { it.endsWith(".pending.json") }?.removeSuffix(".pending.json")?.toIntOrNull()
                ?.takeIf { id -> id > 0 && runCatching { load(id)?.probe }.getOrNull() == true }
        }.sorted()
    }

    fun probeRollback(id: Int, originalTitle: String, status: KwgtWidgetState?, bootCount: Int?): KwgtProbeRollback = synchronized(lock) {
        val pending = load(id)?.takeIf { it.probe } ?: return@synchronized KwgtProbeRollback.Waiting
        val original = File(directory, pending.previous)
        if (!original.isFile) return@synchronized KwgtProbeRollback.Waiting
        when {
            status?.matches(originalTitle) == true && (pending.restoring || !pending.fetched || rebooted(pending, bootCount)) -> {
                remove(File(directory, pending.next))
                remove(record(id))
                KwgtProbeRollback.Restored
            }
            status?.matches(pending.title) == true -> {
                if (!pending.restoring) save(id, pending.copy(restoring = true))
                KwgtProbeRollback.Reload(original)
            }
            else -> KwgtProbeRollback.Waiting
        }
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
        if (pending.probe) return@synchronized false
        when {
            status?.matches(pending.title) == true -> remove(File(directory, pending.previous))
            retireUnfetched && !pending.fetched -> remove(File(directory, pending.next))
            rebooted(pending, bootCount) && status?.configured == true &&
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
        return Pending(previous, next, data.getString("title"), data.getBoolean("fetched"), data.optInt("boot", -1).takeIf { it >= 0 },
            data.optBoolean("probe"), data.optBoolean("restoring"))
    }

    private fun save(id: Int, pending: Pending) = Versioned.writeFile(record(id), 1, JSONObject()
        .put("previous", pending.previous).put("next", pending.next).put("title", pending.title).put("fetched", pending.fetched).put("boot", pending.bootCount)
        .put("probe", pending.probe).put("restoring", pending.restoring))

    private fun rebooted(pending: Pending, bootCount: Int?) =
        bootCount != null && pending.bootCount != null && bootCount > pending.bootCount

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
