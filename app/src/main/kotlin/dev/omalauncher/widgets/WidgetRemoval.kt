package dev.omalauncher.widgets

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal fun moveOwlFilesToTrash(dir: File, removing: List<WidgetSpec>): Boolean {
    if (removing.isEmpty()) return true
    if (removing.distinctBy { it.file }.size != removing.size) return false
    val moved = mutableListOf<Pair<Path, Path>>()
    try {
        for (spec in removing) {
            val file = spec.file
            if (file.parentFile != dir || file.extension != "owl" || !Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) ||
                file.lastModified() != spec.stamp
            ) return false
        }
        val trash = dir.toPath().resolve(".removed")
        if (Files.notExists(trash, NOFOLLOW_LINKS)) Files.createDirectory(trash)
        if (!Files.isDirectory(trash, NOFOLLOW_LINKS)) return false
        val target = if (removing.any { Files.exists(trash.resolve(it.file.name), NOFOLLOW_LINKS) }) {
            Files.createTempDirectory(trash, "owl-")
        } else trash
        for (spec in removing) {
            val file = spec.file.toPath()
            val destination = target.resolve(spec.file.name)
            Files.move(file, destination)
            moved.add(destination to file)
        }
        return true
    } catch (failure: Exception) {
        if (failure !is IOException && failure !is SecurityException) throw failure
        for ((saved, source) in moved.asReversed()) {
            runCatching { Files.move(saved, source) }.onFailure { failure.addSuppressed(it) }
        }
        return false
    }
}
