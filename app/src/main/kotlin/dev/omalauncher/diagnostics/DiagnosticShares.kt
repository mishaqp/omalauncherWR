package dev.omalauncher.diagnostics

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object DiagnosticShares {
    private val generation = MutableStateFlow(0L)
    val revision = generation.asStateFlow()

    private fun folder(cache: File) = File(cache, "share/eta-diagnostics")

    private fun exports(cache: File) = folder(cache).listFiles().orEmpty()
        .filter { it.name.startsWith("export-") && it.isDirectory }

    @Synchronized fun clear(cache: File) {
        generation.value++
        var failed = false
        for (entry in exports(cache)) if (!entry.deleteRecursively()) failed = true
        if (failed) throw IOException("Diagnostics cleanup failed")
    }

    @Synchronized fun prune(cache: File, keep: Int = 8) {
        val cutoff = System.currentTimeMillis() - 3_600_000L
        exports(cache).sortedByDescending(File::lastModified).forEachIndexed { index, old ->
            val zip = old.resolve("owl-diagnostics.zip")
            if (index >= keep || !zip.isFile || zip.lastModified() < cutoff) old.deleteRecursively()
        }
    }

    @Synchronized fun stage(cache: File, expected: Long?, write: (OutputStream) -> Unit): File {
        check(expected == null || expected == revision.value)
        prune(cache, keep = 7)
        val dir = folder(cache).resolve("export-${UUID.randomUUID()}")
        if (!dir.mkdirs()) throw IOException("Cannot create diagnostics export")
        return try {
            dir.resolve("owl-diagnostics.zip").also { it.outputStream().use(write) }
        } catch (failure: Throwable) {
            dir.deleteRecursively()
            throw failure
        }
    }
}
