package dev.omalauncher.eta

import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Lexer
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Source
import dev.omalauncher.widgets.lang.StrPart
import dev.omalauncher.widgets.lang.T
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import org.json.JSONObject

internal enum class EtaWorkshopKind { Program, Game }

internal const val ETA_WORKSHOP_SOURCE_LIMIT = 44 * 1024
private val workshopBlock = Regex("(?ms)^```(?:owl)?[ \\t]*\\r?\\n(.*?)^```[ \\t]*$")

internal data class EtaWorkshopChecked(val source: String, val program: Program) {
    val sha: String = sha256Hex(source.toByteArray(Charsets.UTF_8))
}

internal fun etaCheckWorkshopSource(source: String): EtaWorkshopChecked {
    val code = source.trim()
    require(code.isNotEmpty() && code.toByteArray(Charsets.UTF_8).size <= ETA_WORKSHOP_SOURCE_LIMIT) { "Return one complete app under 44 KiB." }
    val program = try {
        Compiler.compile(code)
    } catch (e: CompileError) {
        throw IllegalArgumentException(Source(code).format(e))
    }
    require(program.kind == OwlKind.App) { "Use app, not widget, face or panel." }
    require(program.level in 8..Compiler.LEVEL) { "Declare meta { owl: 8 } or the minimum level used, up to ${Compiler.LEVEL}." }
    validateEtaVisualProgram(program, code, extraSources = setOf("android.motion", "android.power", "android.media"),
        extraActions = setOf("sound"), extraReports = setOf("read how the phone is tilted while it shows"))
    val bundled = program.globals.filterIsInstance<Global.Asset>().map { it.name }.toSet()
    for (call in Lexer(code).run().windowed(4)) {
        if (!call[0].isId("sound") || !call[1].isP("(")) continue
        val arg = call[2]
        val literal = (arg.parts.singleOrNull() as? StrPart.Lit)?.text
        require(call[3].isP(")") && (literal == "stop" ||
            literal?.takeIf { it.startsWith("asset:") }?.removePrefix("asset:") in bundled || arg.type == T.Ident && arg.text in bundled)) {
            "Use sound with a single embedded audio asset or the literal stop."
        }
    }
    return EtaWorkshopChecked(code, program)
}

internal suspend fun etaGenerateWorkshop(reply: suspend (previous: String?, diagnostic: String?) -> String): EtaWorkshopChecked {
    var previous: String? = null
    var diagnostic: String? = null
    repeat(2) {
        val answer = reply(previous, diagnostic).trim()
        val matches = workshopBlock.findAll(answer).take(2).toList()
        val code = if (matches.size == 1) matches.single().groupValues[1].trim() else answer
        try {
            return etaCheckWorkshopSource(code)
        } catch (error: IllegalArgumentException) {
            previous = code.take(ETA_WORKSHOP_SOURCE_LIMIT)
            diagnostic = error.message.orEmpty().take(2400)
        }
    }
    throw IllegalArgumentException(diagnostic ?: "No valid OWL app was returned.")
}

internal data class EtaWorkshopProject(
    val id: String,
    val kind: EtaWorkshopKind,
    val source: String = "",
    val title: String = "",
    val publishedSha: String? = null,
) {
    val fileName get() = "oml-app-$id.owl"
}

internal class EtaWorkshopFiles(private val privateDir: File, private val menu: File) {
    fun fresh(kind: EtaWorkshopKind) = EtaWorkshopProject(UUID.randomUUID().toString(), kind)

    fun projects(kind: EtaWorkshopKind): List<EtaWorkshopProject> = synchronized(lock) {
        privateDir.listFiles { f -> f.extension == "json" && validWorkshopId(f.nameWithoutExtension) }.orEmpty()
            .sortedByDescending(File::lastModified).mapNotNull { read(it.nameWithoutExtension) }.filter { it.kind == kind }
    }

    fun save(project: EtaWorkshopProject): EtaWorkshopProject = synchronized(lock) {
        require(validWorkshopId(project.id))
        require(project.source.toByteArray(Charsets.UTF_8).size <= ETA_WORKSHOP_SOURCE_LIMIT)
        val bytes = JSONObject().put("kind", project.kind.name).put("source", project.source).put("title", project.title)
            .putOpt("published", project.publishedSha).toString().toByteArray(Charsets.UTF_8)
        writeAtomically(File(privateDir, "${project.id}.json"), bytes)
        project
    }

    fun publish(project: EtaWorkshopProject, reviewedSha: String, beforePublish: () -> Unit = {}): EtaWorkshopProject = synchronized(lock) {
        require(validWorkshopId(project.id))
        val checked = etaCheckWorkshopSource(project.source)
        require(checked.sha == reviewedSha) { "The code changed. Open the new preview first." }
        check(read(project.id) == project) { "The project changed. Reopen it before adding it." }
        val dir = menu.toPath()
        check(Files.isDirectory(dir, NOFOLLOW_LINKS)) { "The OWL app folder is not ready." }
        val target = dir.resolve(project.fileName)
        val staged = Files.createTempFile(dir, ".oml-app-", ".tmp")
        try {
            FileOutputStream(staged.toFile()).use { it.write(checked.source.toByteArray(Charsets.UTF_8)); it.fd.sync() }
            val previous = project.publishedSha
            if (previous != null) {
                check(Files.isRegularFile(target, NOFOLLOW_LINKS) && Files.size(target) <= ETA_WORKSHOP_SOURCE_LIMIT &&
                    sha256Hex(Files.readAllBytes(target)) == previous) { "The installed app changed outside the workshop. It was not overwritten." }
                val before = Files.getLastModifiedTime(target, NOFOLLOW_LINKS).toMillis()
                if (Files.getLastModifiedTime(staged).toMillis() == before) {
                    Files.setLastModifiedTime(staged, java.nio.file.attribute.FileTime.fromMillis(before + 1))
                }
                beforePublish()
                Files.move(staged, target, ATOMIC_MOVE, REPLACE_EXISTING)
            } else {
                check(Files.notExists(target, NOFOLLOW_LINKS)) { "This app filename is already in use." }
                beforePublish()
                Files.move(staged, target)
            }
            save(project.copy(publishedSha = checked.sha))
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    private fun read(id: String): EtaWorkshopProject? = runCatching {
        val file = File(privateDir, "$id.json")
        if (!file.isFile || file.length() > ETA_WORKSHOP_SOURCE_LIMIT * 6L) return null
        val json = JSONObject(file.readText())
        EtaWorkshopProject(id, EtaWorkshopKind.valueOf(json.getString("kind")), json.getString("source"),
            json.optString("title"), json.optString("published").takeIf { it.matches(Regex("[0-9a-f]{64}")) })
    }.getOrNull()

    private companion object {
        val lock = Any()
        val idPattern = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
        fun validWorkshopId(id: String) = idPattern.matches(id)
    }
}

internal class EtaWorkshopDocs(private val read: (String) -> String) {
    private val indexed = setOf("android", "apps", "browser", "declarations", "drawing", "expressions", "faces", "handlers",
        "home", "keybar", "nodes", "panels", "screens", "sharing", "strip", "versions")

    fun requested(answer: String): List<String> {
        val match = Regex("(?i)^DOCS:[ \\t]*([a-z., \\t]{1,90})$").matchEntire(answer.trim()) ?: return emptyList()
        return match.groupValues[1].lowercase().split(',').map { it.trim().removeSuffix(".md") }
            .filter { it in indexed }.distinct().take(2)
    }

    fun supplement(pages: List<String>): String = pages.filter(indexed::contains).distinct().take(2).joinToString("\n\n") { page ->
        "--- $page.md (bundled OWL ${Compiler.LEVEL}) ---\n" + read("widgets/docs/$page.md").take(5500)
    }

    fun context(kind: EtaWorkshopKind, request: String, diagnostic: String): String {
        val base = listOf("apps", "declarations", "nodes", "handlers", "expressions")
        val terms = (request + " " + diagnostic).lowercase()
        val extra = buildList {
            if (kind == EtaWorkshopKind.Game || listOf("canvas", "рису", "спрайт", "3d", "frame").any(terms::contains)) add("drawing")
            if (listOf("android", "музык", "music", "батар", "battery", "motion", "media", "датчик").any(terms::contains)) add("android")
            if (diagnostic.isNotBlank()) add("versions")
        }
        return buildString {
            appendLine("Bundled OWL documentation, compiler level ${Compiler.LEVEL}.")
            appendLine("Available pages: ${indexed.joinToString { "$it.md" }}.")
            val words = Regex("[A-Za-z][A-Za-z0-9_]{2,}").findAll(terms).map { it.value }.toSet() -
                setOf("the", "from", "with", "this", "when", "what", "that", "source")
            for (page in (listOf("apps") + extra + base).distinct()) {
                val doc = read("widgets/docs/$page.md")
                val cap = when (page) { "apps" -> 5400; in extra -> 3550; else -> 2700 }
                val sections = doc.split(Regex("(?m)(?=^#{1,4}\\s)"))
                val selected = if (doc.length <= cap || page == "apps") doc.take(cap) else {
                    val related = sections.drop(1).sortedByDescending { s -> words.count { it in s.lowercase() } }
                    (listOf(doc.take(850)) + related.take(4).map { it.take(1000) }).joinToString("\n\n").take(cap)
                }
                if (length + selected.length > 23_000) break
                appendLine("\n--- $page.md ---")
                appendLine(selected)
            }
        }
    }
}
