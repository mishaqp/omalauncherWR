package dev.omalauncher.storage

import dev.omalauncher.apps.customIconFiles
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
    private val next = work.resolve("new")

    private val idle get() = active.missing && pending.missing && undoRequest.missing
    val hasWork get() = work.directory
    val queued get() = hasWork && (!pending.missing || !undoRequest.missing)
    val canUndo get() = hasWork && idle && previous.directory && previous.resolve("inverse").directory &&
        previous.resolve("inverse/plan.json").regular

    fun queue(tree: File, paths: Set<String>, preferences: String) = synchronized(lock) {
        check(hasWork || work.missing && work.mkdirs())
        check(idle)
        require(paths.all(Tree(tree)::contains))
        clear(next)
        clear(retired)
        plan(next, paths, paths, preferences)
        move(tree, next.resolve("tree"))
        move(next, pending)
    }

    fun undo() = synchronized(lock) {
        check(canUndo)
        clear(retired)
        check(undoRequest.createNewFile())
    }

    fun cancel() = synchronized(lock) {
        if (!hasWork) return@synchronized
        check(active.missing)
        if (!undoRequest.missing) check(undoRequest.delete())
        if (!pending.missing) {
            move(pending, retired)
            clear(retired)
        }
    }

    fun start(): Boolean? = synchronized(lock) {
        if (!hasWork) return null
        if (!active.missing) return recoverSafely()
        val undo = !undoRequest.missing
        if (!undo && pending.missing) return null
        try {
            if (undo) {
                if (pending.missing) {
                    val inverse = previous.resolve("inverse")
                    check(previous.directory && inverse.directory)
                    inverse.resolve("reverting").createNewFile()
                    move(inverse, pending)
                }
                check(undoRequest.delete())
            }
            val request = read(pending)
            val paths = request.getJSONArray("paths").strings().toMutableSet()
            val expected = request.getJSONArray("present").strings().toSet()
            require(paths.containsAll(expected))
            require(files.directory || files.missing)
            val widgets = files.resolve("widgets")
            if (!widgets.missing) {
                require(widgets.directory)
                for (file in checkNotNull(widgets.listFiles())) {
                    if (file.extension == "owl" && !file.name.startsWith('.') && file.regular) {
                        paths.add("widgets/" + file.name)
                    }
                }
                customIconFiles(widgets).values.mapTo(paths) { it.relativeTo(files).invariantSeparatorsPath }
            }
            val staged = Tree(pending.resolve("tree"))
            val desktop = Tree(files)
            val current = mutableSetOf<String>()
            for (name in paths) {
                require((name in staged) == (name in expected))
                if (name in desktop) current.add(name)
            }
            val targets = expected + current
            val inverse = pending.resolve("inverse")
            if (!inverse.missing) {
                check(next.directory || next.mkdir())
                val abandoned = Files.createTempDirectory(next.toPath(), "aborted-")
                move(inverse, abandoned.resolve("inverse").toFile())
            }
            plan(inverse, targets, current, readPreferences())
            move(pending, active)
            for (name in targets) {
                val live = files.resolve(name)
                if (name in current) move(live, active.resolve("inverse/tree").resolve(name))
                if (name in expected) move(active.resolve("tree").resolve(name), live)
            }
            savePreferences(request.getString("preferences"))
            if (!previous.missing) move(previous, retired)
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
        if (!active.missing) {
            val newPaths = read(active).getJSONArray("present").strings().toSet()
            val inverse = read(active.resolve("inverse"))
            val originals = inverse.getJSONArray("present").strings().toSet()
            val desktop = Tree(files)
            val saved = Tree(active.resolve("inverse/tree"))
            val staged = Tree(active.resolve("tree"))
            for (name in inverse.getJSONArray("paths").strings()) {
                if (name in originals && name !in saved) continue
                val live = files.resolve(name)
                if (name in newPaths && name !in staged && name in desktop) move(live, active.resolve("tree").resolve(name))
                if (name in originals) {
                    check(name !in desktop)
                    move(active.resolve("inverse/tree").resolve(name), live)
                }
            }
            savePreferences(inverse.getString("preferences"))
        }
        if (previous.missing && !retired.missing) move(retired, previous)
        val failed = if (active.missing) pending else active
        if (!failed.missing) {
            if (failed.directory && failed.resolve("reverting").regular) {
                check(previous.directory)
                move(failed, previous.resolve("inverse"))
            } else move(failed, retired)
        }
        undoRequest.delete()
        return false
    }

    private fun plan(dir: File, names: Set<String>, present: Collection<String>, preferences: String) {
        check(dir.mkdir())
        val data = JSONObject().put("paths", JSONArray(names)).put("present", JSONArray(present)).put("preferences", preferences)
        Versioned.writeFile(dir.resolve("plan.json"), 1, data)
    }

    private fun read(dir: File): JSONObject {
        val file = dir.resolve("plan.json")
        check(dir.directory && file.regular)
        return checkNotNull(Versioned.readFile(file, 1))
    }

    private class Tree(private val root: File) {
        private val checked = mutableSetOf<File>()

        operator fun contains(name: String): Boolean {
            var current = root
            for (part in name.split('/')) {
                require(part.isNotBlank() && part != "." && part != "..")
                if (checked.add(current)) require(current.directory || current.missing)
                current = current.resolve(part)
            }
            val present = if ('/' in name) current.regular else current.directory
            require(present || current.missing)
            return present
        }
    }

    fun cleanUp() = synchronized(lock) {
        if (hasWork && idle) {
            clear(retired)
            clear(next)
        }
    }

    private fun clear(dir: File) {
        if (!dir.missing) Files.walk(dir.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
    }

    private fun move(from: File, to: File) {
        to.parentFile?.mkdirs()
        check(Files.notExists(to.toPath(), NOFOLLOW_LINKS) && from.renameTo(to))
    }

    private companion object {
        val lock = Any()
        val File.regular get() = Files.isRegularFile(toPath(), NOFOLLOW_LINKS)
        val File.directory get() = Files.isDirectory(toPath(), NOFOLLOW_LINKS)
        val File.missing get() = Files.notExists(toPath(), NOFOLLOW_LINKS)
    }
}
