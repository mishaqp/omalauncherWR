package dev.omalauncher.eta

import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.isPanelWidget
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Source
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONObject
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

    data class SourceFile(val text: String, val sha: String, val name: String)
    data class Saved(val sha: String, val program: Program)

    private fun path(name: String): java.nio.file.Path {
        require(validName(name)) { "Use a visible .owl basename without a path." }
        val dir = directory.toPath()
        require(Files.isDirectory(dir, NOFOLLOW_LINKS)) { "The launcher widget directory is unavailable." }
        return dir.resolve(name)
    }

    fun read(name: String): SourceFile {
        val launcherSource = target == null && name in LAUNCHER_SOURCES
        require(name == target || launcherSource) { "Select this widget in the launcher before reading its source." }
        val file = if (launcherSource) launcherPath(name) else path(name)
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
        return SourceFile(Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), sha256Hex(bytes), file.fileName.toString())
    }

    private fun launcherPath(name: String): java.nio.file.Path {
        val custom = path(name)
        return if (Files.notExists(custom, NOFOLLOW_LINKS)) custom.resolveSibling(LAUNCHER_SOURCES.getValue(name).first) else custom
    }

    fun launcherSources(): List<EtaLauncherOwlSource> {
        if (target != null) return emptyList()
        return LAUNCHER_SOURCES.map { (name, variant) ->
            val stored = runCatching { launcherPath(name).takeIf { Files.isRegularFile(it, NOFOLLOW_LINKS) } }
                .getOrNull()?.fileName?.toString()
            EtaLauncherOwlSource(name, variant.second, stored)
        }
    }

    fun save(name: String, source: String, expectedSha: String?, beforePublish: () -> Unit = {}): Saved =
        prepare(name, source, expectedSha).use { it.publish(beforePublish) }

    class Pending(private val staged: java.nio.file.Path, val publish: (() -> Unit) -> Saved) : java.io.Closeable {
        override fun close() { Files.deleteIfExists(staged) }
    }

    fun prepare(name: String, source: String, expectedSha: String?): Pending {
        require(name !in LAUNCHER_SOURCES) { "Launcher OWL sources are read-only in OML." }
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
        val baseline = if (creating) null else read(name).also {
            require(it.sha == expectedSha) { "The widget changed since owl_read. Read it again before editing." }
            require(!isPanelWidget(name, it.text) && !isPanelWidget(name, source)) {
                "Use the panel tools to manage a bottom bar. Keep an existing grid widget in its original slot."
            }
            require(OwlKind.of(it.text) == program.kind) { "Keep the original OWL declaration type." }
        }
        val original = baseline?.let { old ->
            try { Compiler.compile(old.text) } catch (_: CompileError) { null }
        }
        if (baseline != null && original != null && requiresPreservedBehavior(original, baseline.text)) {
            require(etaPreservesOwlBehavior(baseline.text, source)) {
                "Keep this widget's existing layout structure, buttons, actions and data intact. Change only literal styling values of its existing visual nodes."
            }
        } else {
            validateEtaVisualProgram(program, source)
        }
        if (preservePage && !creating) {
            val originalPage = original?.page ?: if (program.isFace) 0 else 1
            require(program.page == originalPage) { "Keep the widget's page declaration while editing its appearance." }
        }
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

    private fun requiresPreservedBehavior(program: Program, source: String): Boolean = try {
        validateEtaVisualProgram(program, source)
        false
    } catch (_: IllegalArgumentException) {
        true
    }

    companion object {
        internal val publishLock = Any()
        private const val MAX_BYTES = 60 * 1024
        private const val TOO_LARGE = "Eta OWL sources must fit in 60 KiB."
        internal val HOME_KINDS = setOf(OwlKind.Widget, OwlKind.Face)
        internal val LAUNCHER_SOURCES = mapOf(
            WidgetEngine.DRAWER to (WidgetEngine.STOCK_DRAWER to OwlKind.Panel),
            WidgetEngine.STRIP to (WidgetEngine.STOCK_STRIP to OwlKind.Strip),
            WidgetEngine.KEYBAR to (WidgetEngine.STOCK_KEYBAR to OwlKind.Keybar),
        )
        private fun newName() = "eta-${UUID.randomUUID()}.owl"

        fun validName(name: String) = name.length in 5..255 && name.toByteArray().size <= 255 &&
            !name.startsWith('.') && name.endsWith(".owl") && name.none { it == '/' || it == '\\' || it.isISOControl() }
    }
}

internal data class EtaLauncherOwlSource(val file: String, val kind: OwlKind, val storedFile: String?) {
    fun json() = JSONObject().put("file", file).put("kind", kind.word).put("readOnly", true)
        .put("status", when (storedFile) { null -> "unavailable"; file -> "custom"; else -> "stock_fallback" })
        .putOpt("path", storedFile?.let { "${EtaWorkspace.HOME}/.config/omalauncher/widgets/$it" })
}

internal data class EtaOwlLocation(val screen: String, val page: Int, val file: String)

internal data class EtaOwlCandidate(val location: EtaOwlLocation, val title: String, val automatic: Boolean = true)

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

    fun requireAccess(location: EtaOwlLocation, candidates: List<EtaOwlCandidate>) {
        val file = location.file
        val local = candidates.filter { it.location.screen == location.screen && EtaOwlFiles.validName(it.location.file) }
        require(local.count { it.location == location } == 1) {
            "That OWL widget is no longer on the specified screen and page. Refresh owl_list."
        }
        if (target != null) {
            require(target == file) { "Only the OWL file selected for this chat can be edited." }
            return
        }
        require(entryScreen == location.screen && prompt.isNotBlank()) { "The active screen changed. Ask the user which screen and widget they want." }
        val pageRefs = (PAGE_FIRST.findAll(prompt).map { it.groupValues[1] } + PAGE_LAST.findAll(prompt).map { it.groupValues[1] })
            .mapNotNull(String::toIntOrNull).toSet()
        require(pageRefs.isEmpty() || pageRefs.singleOrNull() == location.page) { "The requested page does not match that widget. Use owl_list for the page named by the user." }
        if (FILE_REFERENCE.containsMatchIn(prompt)) {
            val knownFiles = local.map { it.location.file }.distinct()
            val quoted = knownFiles.filter { name ->
                QUOTES.any { (start, end) -> prompt.contains("$start$name$end") }
            }
            val named = quoted.ifEmpty {
                knownFiles.filter { name ->
                    Regex("(?<![\\p{L}\\p{N}\\p{M}._/\\\\-])${Regex.escape(name)}(?![\\p{L}\\p{N}\\p{M}._/\\\\-])").containsMatchIn(prompt)
                }
            }
            require(named.singleOrNull() == file) { "That filename does not match the user's selection. Use the displayed widget names from owl_list." }
        } else {
            val chosenPage = pageRefs.singleOrNull() ?: entryPage
            require(location.page == chosenPage) { "List the active or explicitly requested page instead of assuming another page." }
            val described = local.filter { titleMentioned(it.title) }
            val onPage = local.filter { it.location.page == chosenPage }
            val chosen = if (described.isEmpty()) onPage.filter(EtaOwlCandidate::automatic) else described.filter { it in onPage }
            if (described.isEmpty() && chosenPage == entryPage && chosen.any { it.location == location } && wholePageRequested()) return
            require(chosen.singleOrNull()?.location == location) {
                "No single OWL widget matches that choice on this page. Ask using the displayed widget names, not generated filenames."
            }
        }
    }

    private fun wholePageRequested(): Boolean {
        val text = prompt.trim().trimEnd('.', '!').lowercase().replace(WHITESPACE, " ")
        val action = PAGE_ACTION.find(text) ?: return false
        return text.substring(action.range.last + 1).replace(PAGE_STYLE, "") in PAGE_TARGETS
    }

    private fun titleMentioned(title: String): Boolean {
        val words = title.trim().split(WHITESPACE).filter(String::isNotEmpty)
        if (words.isEmpty() || words.sumOf(String::length) < 2) return false
        val name = words.joinToString("\\s+") { Regex.escape(it) }
        return Regex("(?<![\\p{L}\\p{N}\\p{M}])$name(?![\\p{L}\\p{N}\\p{M}])", RegexOption.IGNORE_CASE).containsMatchIn(prompt)
    }

    fun recordRead(location: EtaOwlLocation, sha: String) {
        reads[location] = sha
    }

    fun requireRead(location: EtaOwlLocation, sha: String?) {
        require(sha != null && reads[location] == sha) { "Read this exact file on its current screen and page with owl_read for this request, then supply that base_sha256." }
    }

    private companion object {
        val QUOTES = listOf("`" to "`", "\"" to "\"", "'" to "'", "«" to "»", "“" to "”")
        val WHITESPACE = Regex("\\s+")
        val FILE_REFERENCE = Regex("[\\p{L}\\p{N}_.-]\\.owl", RegexOption.IGNORE_CASE)
        val PAGE_ACTION = Regex(
            """^(?:(?:пожалуйста|please),? )?(?:(?:максимально|полностью) )?""" +
                """(?:переделай|переоформи|настрой|измени|к[ао]ст[ао]мизируй|redesign|restyle|customi[sz]e) (?:(?:максимально|полностью) )?""",
        )
        val PAGE_TARGETS = setOf(
            "этот экран", "весь экран", "текущий экран", "этот рабочий стол", "весь рабочий стол",
            "эту страницу", "всю страницу", "текущую страницу", "все виджеты на этой странице", "все owl виджеты на этой странице",
            "this page", "this screen", "this home screen", "the entire page", "the entire home screen",
            "all widgets on this page", "all owl widgets on this page",
        )
        val PAGE_STYLE = Regex(""" (?:целиком|полностью|под обои|в одном стиле|в едином стиле|to match the wallpaper)$""")
        val PAGE_FIRST = Regex("""(?iu)(?:^|[^\p{L}\p{N}])(?:pages?|страниц[а-яё]*|стр\.)\s*[№#]?\s*(-?\d+)\b""")
        val PAGE_LAST = Regex("""(?iu)(?<![\p{L}\p{N}])(-?\d+)(?:-?(?:й|я|ю|ую|ой|ая|ою|st|nd|rd|th))?\s+(?:pages?|страниц[а-яё]*|стр\.)(?!\p{L})""")
    }
}
