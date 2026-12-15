package dev.omalauncher.ui.files

import dev.omalauncher.FilesActivity
import dev.omalauncher.linux.GuestEntry

internal const val PhoneSources = FilesFs.PHONE + "/"

internal class WindowDirectories {
    private val paths = mutableMapOf<String, String>()

    fun current(id: String, installed: Boolean): String =
        paths[id]?.takeIf { installed || it.startsWith(PhoneSources) }
            ?: if (installed) FilesActivity.DEFAULT_PATH else PhoneSources

    fun visit(id: String, path: String) {
        paths[id] = path
    }

    fun forget(id: String) {
        paths.remove(id)
    }
}

internal fun windowParent(path: String): String? =
    when (path) {
        PhoneSources -> null
        "/" -> PhoneSources
        else -> path.substringBeforeLast('/').let {
            when (it) {
                "" -> "/"
                FilesFs.PHONE -> PhoneSources
                else -> it
            }
        }
    }

internal fun windowDocuments(entries: List<GuestEntry>): List<GuestEntry> {
    val counts = entries.groupingBy { it.path }.eachCount()
    return entries.filter { e ->
        e.name.isNotBlank() && e.name != "." && e.name != ".." && '/' !in e.name && counts[e.path] == 1
    }
}
