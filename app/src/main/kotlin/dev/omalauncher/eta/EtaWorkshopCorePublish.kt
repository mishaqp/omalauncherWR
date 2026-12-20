package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Col
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Ev
import dev.omalauncher.widgets.lang.Fn
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Gradient
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Mesh
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.PersistedValues
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.FileTime

private fun Ev.initialKind() = when (const) {
    is Num -> "number"
    is Str -> "string"
    is Bool -> "boolean"
    is Lst -> "list"
    is Obj -> "map"
    is Col -> "color"
    is Gradient -> "gradient"
    is Mesh -> "mesh"
    is Fn -> "function"
    Null -> "null"
    null -> "dynamic expression"
}

internal fun etaCheckWorkshopPersist(previous: Program, next: Program) {
    val updated = PersistedValues.slots(next).map(next.globals::get).associateBy { it.name }
    for (slot in PersistedValues.slots(previous)) {
        val old = previous.globals[slot]
        val replacement = updated[old.name]
        when (old) {
            is Global.State -> require(replacement is Global.State && old.init.initialKind() == replacement.init.initialKind()) {
                "To keep saved data, preserve state ${old.name} with persist and its original initializer type (${old.init.initialKind()})."
            }
            is Global.Sampled -> require(replacement is Global.Sampled && replacement.keep >= old.keep &&
                old.of.initialKind() == replacement.of.initialKind()) {
                "Keep let ${old.name} = history(…, ${old.keep}) persist with at least ${old.keep} samples of the original kind (${old.of.initialKind()})."
            }
            else -> error("Cannot safely update the saved value ${old.name}.")
        }
    }
}

internal class EtaWorkshopPublish(
    val project: EtaWorkshopProject,
    val stamp: Long,
    val requireCurrent: () -> Unit,
    val rollback: () -> Unit,
)

internal class EtaWorkshopTarget(menu: File, project: EtaWorkshopProject) {
    private val dir = menu.toPath()
    private val target = dir.resolve(project.fileName)
    private val previousSha = project.publishedSha

    private fun requireDirectory() {
        check(Files.isDirectory(dir, NOFOLLOW_LINKS)) { "The OWL folder is not ready." }
    }

    private fun verified(sha: String): ByteArray {
        requireDirectory()
        check(Files.isRegularFile(target, NOFOLLOW_LINKS)) { CHANGED }
        val bytes = Files.newByteChannel(target, READ, NOFOLLOW_LINKS).use { channel ->
            val length = channel.size()
            check(length in 1..ETA_WORKSHOP_INSTALL_LIMIT.toLong()) { CHANGED }
            val buffer = ByteBuffer.allocate(length.toInt())
            while (buffer.hasRemaining()) check(channel.read(buffer) > 0) { CHANGED }
            check(channel.size() == length) { CHANGED }
            buffer.array()
        }
        check(sha256Hex(bytes) == sha) { CHANGED }
        return bytes
    }

    fun checkUpdate(checked: EtaWorkshopChecked): ByteArray? {
        requireDirectory()
        if (previousSha == null) {
            check(Files.notExists(target, NOFOLLOW_LINKS)) { "This project is already installed. Use the copy button to create a new project." }
            return null
        }
        val previous = verified(previousSha)
        val installed = try {
            Compiler.compile(previous.toString(Charsets.UTF_8))
        } catch (_: CompileError) {
            error("Cannot verify saved data in the installed OWL source. Restore the installed source before updating.")
        }
        require(installed.kind == checked.program.kind) { "Keep the original OWL declaration type." }
        etaCheckWorkshopPersist(installed, checked.program)
        return previous
    }

    private fun modified() = Files.getLastModifiedTime(target, NOFOLLOW_LINKS).toMillis()

    fun requireCurrent(sha: String, stamp: Long) {
        verified(sha)
        check(modified() == stamp) { CHANGED }
    }

    fun restore(previous: ByteArray?, sha: String, stamp: Long) {
        if (previous == null) {
            synchronized(EtaOwlFiles.publishLock) {
                requireCurrent(sha, stamp)
                Files.delete(target)
            }
        } else {
            install(previous, sha) { check(modified() == stamp) { CHANGED } }
        }
    }

    fun install(bytes: ByteArray, expectedSha: String?, beforePublish: () -> Unit): Long {
        requireDirectory()
        require(bytes.size in 1..ETA_WORKSHOP_INSTALL_LIMIT)
        val staged = Files.createTempFile(dir, ".oml-workshop-", ".tmp")
        try {
            FileOutputStream(staged.toFile()).use { it.write(bytes); it.fd.sync() }
            synchronized(EtaOwlFiles.publishLock) {
                beforePublish()
                requireDirectory()
                if (expectedSha == null) {
                    check(Files.notExists(target, NOFOLLOW_LINKS)) { "This project is already installed. Use the copy button to create a new project." }
                } else {
                    verified(expectedSha)
                    val before = modified()
                    if (Files.getLastModifiedTime(staged).toMillis() == before) {
                        Files.setLastModifiedTime(staged, FileTime.fromMillis(before + 1))
                    }
                }
                val stamp = Files.getLastModifiedTime(staged).toMillis()
                if (expectedSha == null) Files.move(staged, target)
                else Files.move(staged, target, ATOMIC_MOVE, REPLACE_EXISTING)
                return stamp
            }
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    private companion object {
        const val CHANGED = "The installed OWL file changed outside the workshop. Make a separate copy to keep both versions."
    }
}
