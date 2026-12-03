package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Source
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.nio.file.FileAlreadyExistsException
import java.util.UUID
import java.nio.file.attribute.FileTime

internal class EtaOwlFiles(private val directory: File, private val target: String?) {
    @Volatile var creationFile = newName()
        private set

    data class SourceFile(val text: String, val sha: String)
    data class Saved(val sha: String, val program: Program)

    private fun path(name: String): java.nio.file.Path {
        require(validName(name)) { "Use a visible .owl basename without a path." }
        val dir = directory.toPath()
        require(Files.isDirectory(dir, NOFOLLOW_LINKS)) { "The launcher widget directory is unavailable." }
        return dir.resolve(name)
    }

    fun read(name: String): SourceFile {
        require(name == target) { "Select this widget in the launcher before reading its source." }
        val file = path(name)
        require(Files.isRegularFile(file, NOFOLLOW_LINKS)) { "The selected source is missing or is not a regular file." }
        val bytes = Files.newByteChannel(file, READ, NOFOLLOW_LINKS).use { channel ->
            val size = channel.size()
            require(size <= MAX_BYTES) { TOO_LARGE }
            val buffer = ByteBuffer.allocate(size.toInt() + 1)
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) < 0) break
            }
            require(buffer.hasRemaining()) { "The widget changed while being read. Read it again." }
            buffer.array().copyOf(buffer.position())
        }
        return SourceFile(Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), sha256Hex(bytes))
    }

    fun save(name: String, source: String, expectedSha: String?, beforePublish: () -> Unit = {}): Saved {
        val file = path(name)
        val creating = target == null
        if (creating) {
            require(name == creationFile && expectedSha == null) { "Use creationFile from owl_list for a new independent page." }
        } else {
            require(target == name && expectedSha != null) { "Edit only the selected .owl with the base_sha256 returned by owl_read." }
        }
        require(source.length <= MAX_BYTES) { TOO_LARGE }
        val encoded = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(source))
        require(encoded.remaining() <= MAX_BYTES) { TOO_LARGE }
        val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        val program = try {
            Compiler.compile(source)
        } catch (e: CompileError) {
            throw IllegalArgumentException(Source(source).format(e))
        }
        require(if (creating) program.isFace else program.kind in HOME_KINDS) { "Create a face, or edit the selected home widget or face in its original kind." }
        validateEtaVisualProgram(program, source)
        val hash = sha256Hex(bytes)
        val staged = Files.createTempFile(file.parent, ".eta-", ".tmp")
        try {
            FileOutputStream(staged.toFile()).use { it.write(bytes); it.fd.sync() }
            synchronized(publishLock) {
                if (creating) {
                    require(name == creationFile) { "The page creation request was already used. Check owl_list." }
                    if (Files.exists(file, NOFOLLOW_LINKS)) {
                        creationFile = newName()
                        throw FileAlreadyExistsException(name)
                    }
                    beforePublish()
                    Files.move(staged, file)
                    creationFile = newName()
                } else {
                    val current = read(name)
                    require(current.sha == expectedSha) { "The widget changed since owl_read. Read it again before editing." }
                    require(OwlKind.of(current.text) == program.kind) { "Keep the original OWL declaration type." }
                    val before = Files.getLastModifiedTime(file, NOFOLLOW_LINKS).toMillis()
                    if (Files.getLastModifiedTime(staged).toMillis() == before) {
                        Files.setLastModifiedTime(staged, FileTime.fromMillis(before + 1))
                    }
                    beforePublish()
                    Files.move(staged, file, ATOMIC_MOVE, REPLACE_EXISTING)
                }
            }
        } finally {
            Files.deleteIfExists(staged)
        }
        return Saved(hash, program)
    }

    companion object {
        private val publishLock = Any()
        private const val MAX_BYTES = 60 * 1024
        private const val TOO_LARGE = "Eta OWL sources must fit in 60 KiB."
        internal val HOME_KINDS = setOf(OwlKind.Widget, OwlKind.Face)
        private fun newName() = "eta-${UUID.randomUUID()}.owl"

        fun validName(name: String) = name.length in 5..255 && name.toByteArray().size <= 255 &&
            !name.startsWith('.') && name.endsWith(".owl") && name.none { it == '/' || it == '\\' || it.isISOControl() }
    }
}
