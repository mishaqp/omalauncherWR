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

internal class EtaOwlFiles(private val directory: File, private val target: String?, private val preservePage: Boolean = false) {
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

    fun save(name: String, source: String, expectedSha: String?, beforePublish: () -> Unit = {}): Saved =
        prepare(name, source, expectedSha).use { it.publish(beforePublish) }

    class Pending(private val staged: java.nio.file.Path, val publish: (() -> Unit) -> Saved) : java.io.Closeable {
        override fun close() { Files.deleteIfExists(staged) }
    }

    fun prepare(name: String, source: String, expectedSha: String?): Pending {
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
        } catch (e: Throwable) {
            Files.deleteIfExists(staged)
            throw e
        }
        return Pending(staged) { beforePublish ->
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
                    if (preservePage) {
                        val originalPage = try { Compiler.compile(current.text).page } catch (_: CompileError) { if (program.isFace) 0 else 1 }
                        require(program.page == originalPage) { "Keep the widget's page declaration while editing its appearance." }
                    }
                    val before = Files.getLastModifiedTime(file, NOFOLLOW_LINKS).toMillis()
                    if (Files.getLastModifiedTime(staged).toMillis() == before) {
                        Files.setLastModifiedTime(staged, FileTime.fromMillis(before + 1))
                    }
                    beforePublish()
                    Files.move(staged, file, ATOMIC_MOVE, REPLACE_EXISTING)
                }
            }
            Saved(hash, program)
        }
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

internal data class EtaOwlLocation(val screen: String, val page: Int, val file: String)

internal class EtaOwlSelection(private val target: String?) {
    private var prompt = ""
    private var entryScreen: String? = null
    private var entryPage: Int? = null
    private val reads = mutableMapOf<EtaOwlLocation, String>()

    fun usePrompt(prompt: String, screen: String, page: Int) {
        this.prompt = prompt
        entryScreen = screen
        entryPage = page
        reads.clear()
    }

    fun requireAccess(location: EtaOwlLocation, knownFiles: List<String>, widgetCount: Int) {
        val file = location.file
        require(EtaOwlFiles.validName(file) && file in knownFiles) { "That OWL file is no longer installed. Refresh owl_list." }
        if (target != null) {
            require(target == file) { "Only the OWL file selected for this chat can be edited." }
            return
        }
        require(entryScreen == location.screen && prompt.isNotBlank()) { "The active screen changed. Ask the user which screen and widget they want." }
        val pageRefs = (PAGE_FIRST.findAll(prompt).map { it.groupValues[1] } + PAGE_LAST.findAll(prompt).map { it.groupValues[1] })
            .mapNotNull(String::toIntOrNull).toSet()
        require(pageRefs.isEmpty() || pageRefs.singleOrNull() == location.page) { "The requested page does not match that widget. Use owl_list for the page named by the user." }
        if (prompt.contains(".owl", ignoreCase = true)) {
            val quoted = knownFiles.distinct().filter { name ->
                QUOTES.any { (start, end) -> prompt.contains("$start$name$end") }
            }
            val named = quoted.ifEmpty {
                knownFiles.distinct().filter { name ->
                    Regex("(?<![\\p{L}\\p{N}\\p{M}._/\\\\-])${Regex.escape(name)}(?![\\p{L}\\p{N}\\p{M}._/\\\\-])").containsMatchIn(prompt)
                }
            }
            require(named.singleOrNull() == file) { "Ask the user for the exact .owl filename from owl_list in this chat." }
        } else {
            require(location.page == entryPage || location.page in pageRefs) { "List the requested page. Ask for the exact .owl filename to work on another page." }
            require(widgetCount == 1) { "This page has several widgets. List its candidates and ask the user to reply with the exact .owl filename here." }
        }
    }

    fun recordRead(location: EtaOwlLocation, sha: String) {
        reads[location] = sha
    }

    fun requireRead(location: EtaOwlLocation, sha: String?) {
        require(sha != null && reads[location] == sha) { "Read this exact file on its current screen and page with owl_read for this request, then supply that base_sha256." }
    }

    private companion object {
        val QUOTES = listOf("`" to "`", "\"" to "\"", "'" to "'", "«" to "»", "“" to "”")
        val PAGE_FIRST = Regex("""(?iu)(?:^|[^\p{L}\p{N}])(?:pages?|страниц[а-яё]*|стр\.)\s*[№#]?\s*(-?\d+)\b""")
        val PAGE_LAST = Regex("""(?iu)(?<![\p{L}\p{N}])(-?\d+)(?:-?(?:й|я|ю|ую|ой|ая|ою|st|nd|rd|th))?\s+(?:pages?|страниц[а-яё]*|стр\.)(?!\p{L})""")
    }
}
