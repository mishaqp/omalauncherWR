package dev.omalauncher.backup

import android.util.Log
import androidx.annotation.WorkerThread
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.upgrade.writeAtomically
import java.io.File
import java.io.IOException

interface PrefsAccess {
    fun read(name: String): Map<String, Any>

    fun change(
        name: String,
        remove: Set<String>,
        put: Map<String, Any>,
    )
}

fun PrefsAccess.saved(parts: Set<BackupPart>): SavedPrefs =
    BackupContents.prefs.mapValues { (name, prefs) -> read(name).filterKeys { prefs.partOf(it) in parts } }.filterValues { it.isNotEmpty() }

enum class SwapOutcome {
    Imported,
    Failed,
}

class BackupSwap(
    private val filesDir: File,
    private val prefs: PrefsAccess,
    private val eta: File? = null,
) {
    private val dir = File(filesDir, BackupContents.DIR)
    private val ready = File(dir, "ready")
    private val previous = File(dir, "previous")
    val staging = File(dir, "staging")

    @WorkerThread
    fun clearStaging() = LauncherData.deleteTree(staging)

    @WorkerThread
    fun prepareEta(prepare: (File) -> Unit) {
        val root = requireNotNull(eta)
        val output = File(staging, ETA_STAGE)
        LauncherData.deleteTree(output)
        val before = root.walkTopDown().maxDepth(2).filter { it.isFile }.associate { it.relativeTo(root).path to stamp(it) }
        prepare(output)
        val paths = output.walkTopDown().filter { it.isFile }.map { it.relativeTo(output).path }.toList()
        val plan = paths.joinToString("\n") { path -> "${before[path] ?: "-"} $path" }
        writeAtomically(File(staging, PLAN), plan.toByteArray())
    }

    private fun stamp(file: File) = if (file.exists()) "${file.length()}:${file.lastModified()}" else "-"

    @WorkerThread
    fun commit() {
        LauncherData.deleteTree(previous)
        move(staging, ready)
    }

    fun pending() = ready.exists()

    @WorkerThread
    fun apply(): SwapOutcome {
        val outcome =
            try {
                val parts = BackupFile.info(File(ready, BackupFile.MANIFEST).readText()).parts
                try {
                    if (BackupPart.Home in parts) keepOwnWidgets()
                    for (path in parts.flatMap { it.roots }) swap(path)
                    if (BackupPart.Eta in parts) swapEta()
                    swapPrefs(parts)
                    SwapOutcome.Imported
                } catch (e: Exception) {
                    rollBack(parts)
                    throw e
                }
            } catch (e: Exception) {
                Log.e("backup", "import failed", e)
                SwapOutcome.Failed
            }
        runCatching { LauncherData.deleteTree(ready) }
        runCatching { LauncherData.deleteTree(previous) }
        return outcome
    }

    private fun keepOwnWidgets() {
        val done = File(ready, "merged")
        if (done.exists()) return
        WidgetMerge(filesDir, ready).keepOwn()
        done.createNewFile()
    }

    private fun etaPlan(): List<Pair<String, File>> {
        val root = requireNotNull(eta)
        return File(ready, PLAN).readLines().map { row ->
            val relative = row.substringAfter(' ')
            require(relative.split('/').all { it.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,255}")) })
            row.substringBefore(' ') to File(root, relative)
        }
    }

    private fun swapEta() {
        for ((expected, current) in etaPlan()) {
            val path = "$ETA_STAGE/${current.relativeTo(requireNotNull(eta)).path}"
            if (File(ready, path).exists() && !File(previous, path).exists() && stamp(current) != expected) {
                throw IOException("Eta changed during import")
            }
            swapFile(path, current)
        }
    }

    private fun swap(path: String) = swapFile("${BackupFile.FILES}/$path", File(filesDir, path))

    private fun swapFile(path: String, current: File) {
        val new = File(ready, path)
        if (!new.exists()) return
        val old = File(previous, path)
        if (!old.exists() && !absent(old).exists()) {
            if (current.exists()) {
                move(current, old)
            } else {
                old.parentFile?.mkdirs()
                absent(old).createNewFile()
            }
        }
        move(new, current)
    }

    private fun absent(file: File) = File("${file.path}.absent")

    private fun swapPrefs(parts: Set<BackupPart>) {
        val new = File(ready, BackupFile.PREFS)
        if (!new.exists()) return
        val old = File(previous, BackupFile.PREFS)
        if (!old.exists()) writeAtomically(old, BackupFile.encodePrefs(prefs.saved(parts)).toByteArray())
        put(BackupFile.decodePrefs(new.readText(), parts), parts)
        if (!new.delete()) throw IOException("can't delete $new")
    }

    private fun put(
        values: SavedPrefs,
        parts: Set<BackupPart>,
    ) {
        for ((name, saved) in BackupContents.prefs) {
            val put = values[name].orEmpty()
            prefs.change(name, prefs.read(name).keys.filter { saved.partOf(it) in parts }.toSet() + saved.clearedWith(parts) - put.keys, put)
        }
    }

    private fun rollBack(parts: Set<BackupPart>) {
        fun restore(path: String, current: File) {
            val old = File(previous, path)
            if (!old.exists() && !absent(old).exists()) return
            runCatching {
                LauncherData.deleteTree(current)
                if (old.exists()) move(old, current)
            }
        }
        for (path in parts.flatMap { it.roots }) restore("${BackupFile.FILES}/$path", File(filesDir, path))
        if (BackupPart.Eta in parts && File(ready, PLAN).isFile) {
            for ((_, current) in etaPlan()) restore("$ETA_STAGE/${current.relativeTo(requireNotNull(eta)).path}", current)
        }
        val old = File(previous, BackupFile.PREFS)
        if (old.exists()) runCatching { put(BackupFile.decodePrefs(old.readText(), parts), parts) }
    }

    private companion object {
        const val ETA_STAGE = "eta-restore"
        const val PLAN = "eta-plan"
    }

    private fun move(
        from: File,
        to: File,
    ) {
        to.parentFile?.mkdirs()
        if (!from.renameTo(to)) throw IOException("can't move $from to $to")
    }
}
