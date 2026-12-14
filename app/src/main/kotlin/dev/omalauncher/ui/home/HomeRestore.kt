package dev.omalauncher.ui.home

import dev.omalauncher.system.readUpTo
import dev.omalauncher.theme.Style
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class HomeSnapshot(
    val screens: Map<Screen, HomeLayout>,
    val dock: DockRecord,
    val studio: Map<StudioTarget, StudioRecord>,
) {
    val backup = HomeBackup(screens, dock.current, studio.mapValues { it.value.current }.filterValues { it != StudioLayout() })
}

internal class HomeRestore(private val dock: DockStore, private val studio: StudioStore, private val undo: File) {
    private val pending = File(undo.parentFile, "${undo.name}.pending")

    private fun recoveryFile() = if (Files.notExists(pending.toPath(), NOFOLLOW_LINKS)) undo else pending

    suspend fun hasUndo() = withContext(Dispatchers.IO) { Files.isRegularFile(recoveryFile().toPath(), NOFOLLOW_LINKS) }

    suspend fun previous(style: Style = Style()) = withContext(Dispatchers.IO) {
        val path = recoveryFile().toPath()
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw IOException()
        Files.newInputStream(path, NOFOLLOW_LINKS).use { HomeBackup.decode(it.readUpTo(MAX_HOME_BACKUP + 1), style) }
    }

    private suspend fun checkpoint(backup: HomeBackup, style: Style) = withContext(Dispatchers.IO) {
        val bytes = backup.encode(style)
        require(HomeBackup.decode(bytes, style) == backup)
        val temp = File(pending.parentFile, ".${pending.name}.tmp")
        for (file in listOf(undo, pending, temp)) {
            val path = file.toPath()
            if (!Files.notExists(path, NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw IOException()
                if (file == temp) Files.delete(path)
                if (file == pending && !pending.renameTo(undo)) throw IOException()
            }
        }
        writeAtomically(pending, bytes)
    }

    private suspend fun finish(success: Boolean) = withContext(Dispatchers.IO) {
        if (success) pending.renameTo(undo) else pending.delete()
    }

    suspend fun capture(screens: Map<Screen, HomeLayout>) = withContext(Dispatchers.IO) {
        val record = dock.load()
        val targets = HomeBackup(screens, record.current, emptyMap()).targets
        HomeSnapshot(screens, record, targets.associateWith { studio.load(it) })
    }

    suspend fun apply(base: HomeSnapshot, next: HomeBackup, style: Style = Style(), replacePages: suspend () -> Boolean): HomeSnapshot =
        lock.withLock {
            if (next.widgets != base.backup.widgets) throw HomeMismatch()
            if (capture(base.screens) != base) throw HomeChanged()
            if (base.backup == next) return@withLock base
            withContext(NonCancellable) {
                checkpoint(base.backup, style)
                val written = linkedMapOf<StudioTarget, StudioRecord>()
                var changed: DockRecord? = null
                try {
                    for ((target, record) in base.studio) {
                        val layout = next.studio[target] ?: StudioLayout()
                        if (record.current != layout) written[target] = studio.save(target, record, layout)
                    }
                    if (base.dock.current != next.dock) changed = dock.save(base.dock, next.dock)
                    val result = HomeSnapshot(next.screens, changed ?: base.dock, base.studio + written)
                    if (capture(base.screens).copy(screens = next.screens) != result) throw HomeChanged()
                    if (!replacePages()) throw HomeChanged()
                    finish(success = true)
                    result
                } catch (failure: Exception) {
                    var recovered = true
                    if (changed != null) {
                        runCatching { dock.save(changed, base.dock.current) }.onFailure { recovered = false }
                    }
                    for ((target, saved) in written) {
                        runCatching { studio.save(target, saved, base.studio.getValue(target).current) }.onFailure { recovered = false }
                    }
                    if (!recovered || !finish(success = false)) throw HomeRecovery()
                    throw failure
                }
            }
        }

    private companion object {
        val lock = Mutex()
    }
}
