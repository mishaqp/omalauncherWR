package dev.omalauncher.storage

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.strings
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.json.JSONArray
import org.json.JSONObject

internal class DesktopSwap(
    private val files: File,
    private val work: File,
    private val readPreferences: () -> String,
    private val savePreferences: (String) -> Unit,
) {
    private val pending = work.resolve("pending")
    private val active = work.resolve("applying")
    private val previous = work.resolve("previous")
    private val undoRequest = work.resolve("undo")
    private val retired = work.resolve("retired")

    val queued get() = pending.exists() || undoRequest.exists()
    val canUndo get() = previous.resolve("inverse").isDirectory && !queued

    fun queue(tree: File, paths: Set<String>, preferences: String) = synchronized(lock) {
        check(!queued && !active.exists())
        val next = work.resolve("new")
        clear(next)
        clear(retired)
        require(paths.all { tree.resolve(it).exists() })
        plan(next, paths, paths, preferences)
        move(tree, next.resolve("tree"))
        move(next, pending)
    }

    fun undo() = synchronized(lock) {
        check(canUndo && !active.exists())
        clear(retired)
        check(undoRequest.createNewFile())
    }

    fun cancel() = synchronized(lock) {
        check(!active.exists())
        if (undoRequest.exists()) check(undoRequest.delete())
        if (pending.exists()) {
            move(pending, retired)
            clear(retired)
        }
    }

    fun start(): Boolean? = synchronized(lock) {
        if (!work.exists()) return null
        if (active.exists()) return recoverSafely()
        if (!queued) return null
        try {
            if (undoRequest.exists()) {
                if (!pending.exists()) {
                    val inverse = previous.resolve("inverse")
                    inverse.resolve("reverting").createNewFile()
                    move(inverse, pending)
                }
                check(undoRequest.delete())
            }
            val request = read(pending)
            val targets = request.getJSONArray("paths").strings().toMutableSet()
            val widgets = files.resolve("widgets")
            if (!Files.notExists(widgets.toPath(), NOFOLLOW_LINKS)) {
                require(Files.isDirectory(widgets.toPath(), NOFOLLOW_LINKS))
                for (file in checkNotNull(widgets.listFiles())) {
                    if (file.extension == "owl" && !file.name.startsWith('.') && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) {
                        targets.add("widgets/" + file.name)
                    }
                }
            }
            val expected = request.getJSONArray("present").strings().toSet()
            for (name in targets) {
                val source = pending.resolve("tree").resolve(name)
                require(source.exists() == (name in expected))
                val live = destination(name)
                if (live.exists()) require(if ('/' in name) live.isFile else live.isDirectory)
            }
            val inverse = pending.resolve("inverse")
            plan(inverse, targets, targets.filter { files.resolve(it).exists() }, readPreferences())
            move(pending, active)
            for (name in targets) {
                val live = files.resolve(name)
                val incoming = active.resolve("tree").resolve(name)
                if (live.exists()) move(live, active.resolve("inverse/tree").resolve(name))
                if (incoming.exists()) move(incoming, live)
            }
            savePreferences(request.getString("preferences"))
            if (previous.exists()) move(previous, retired)
            move(active, previous)
            true
        } catch (_: Exception) {
            recoverSafely()
        }
    }

    private fun recoverSafely(): Boolean = try {
        recover()
    } catch (_: Exception) {
        false
    }

    private fun recover(): Boolean {
        if (active.exists()) {
            val inverse = read(active.resolve("inverse"))
            val newPaths = read(active).getJSONArray("present").strings().toSet()
            for (name in inverse.getJSONArray("paths").strings()) {
                val live = destination(name)
                val original = active.resolve("inverse/tree").resolve(name)
                val incoming = active.resolve("tree").resolve(name)
                if (name in newPaths && !incoming.exists() && live.exists()) move(live, incoming)
                if (original.exists()) move(original, live)
            }
            savePreferences(inverse.getString("preferences"))
        }
        if (!previous.exists() && retired.exists()) move(retired, previous)
        val failed = if (active.exists()) active else pending
        if (failed.exists()) {
            if (failed.resolve("reverting").exists()) move(failed, previous.resolve("inverse"))
            else move(failed, retired)
        }
        undoRequest.delete()
        return false
    }

    private fun plan(dir: File, names: Set<String>, present: Collection<String>, preferences: String) {
        dir.mkdirs()
        val data = JSONObject().put("paths", JSONArray(names)).put("present", JSONArray(present)).put("preferences", preferences)
        Versioned.writeFile(dir.resolve("plan.json"), 1, data)
    }

    private fun read(dir: File) = checkNotNull(Versioned.readFile(dir.resolve("plan.json"), 1))

    private fun destination(name: String): File {
        var current = files
        for (part in name.split('/')) {
            require(part.isNotBlank() && part != "." && part != "..")
            current = current.resolve(part)
            require(!Files.isSymbolicLink(current.toPath()))
        }
        return current
    }

    fun cleanUp() = synchronized(lock) {
        if (!queued && !active.exists()) clear(retired)
    }

    private fun clear(dir: File) {
        if (dir.exists()) Files.walk(dir.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
    }

    private fun move(from: File, to: File) {
        to.parentFile?.mkdirs()
        check(Files.notExists(to.toPath(), NOFOLLOW_LINKS) && from.renameTo(to))
    }

    private companion object {
        val lock = Any()
    }
}
