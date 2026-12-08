package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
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
import java.util.Base64
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaWorkshopKind { Program, Game }

internal const val ETA_WORKSHOP_SOURCE_LIMIT = 44 * 1024
internal const val ETA_WORKSHOP_MESSAGE_LIMIT = 256
private val workshopBlock = Regex("(?ms)^```(?:owl)?[ \\t]*\\r?\\n(.*?)^```[ \\t]*$")

internal data class EtaWorkshopChecked(val source: String, val program: Program, val installSource: String = source) {
    val sha: String = sha256Hex(installSource.toByteArray(Charsets.UTF_8))
}

internal fun etaCheckWorkshopSource(
    source: String, assets: List<EtaWorkshopImageRef> = emptyList(), load: (EtaWorkshopImageRef) -> ByteArray = { error("No resource storage") },
): EtaWorkshopChecked {
    val code = source.trim()
    require(code.isNotEmpty() && code.toByteArray(Charsets.UTF_8).size <= ETA_WORKSHOP_SOURCE_LIMIT) { "Return one complete app under 44 KiB." }
    var install = code
    val program = try {
        val tokens = Lexer(code).run()
        val refs = tokens.mapNotNull { token ->
            when (token.type) {
                T.Ident -> token.text.takeIf { it.startsWith(ETA_WORKSHOP_IMAGE_SYMBOL) }
                T.Str -> (token.parts.singleOrNull() as? StrPart.Lit)?.text?.takeIf { it.startsWith("asset:$ETA_WORKSHOP_IMAGE_SYMBOL") }
                    ?.removePrefix("asset:")
                else -> null
            }
        }.distinct()
        if (refs.isNotEmpty()) {
            val close = tokens.getOrNull(tokens.size - 2)
            require(tokens.firstOrNull()?.isId("app") == true && close?.isP("}") == true) { "Use one complete OWL app block." }
            val catalogue = assets.associateBy { it.symbol }
            require(refs.size <= ETA_WORKSHOP_ASSET_LIMIT)
            val embedded = refs.joinToString("\n", prefix = "\n", postfix = "\n") { symbol ->
                val ref = requireNotNull(catalogue[symbol]) { "Use an image identifier from the attached project resource list." }
                val bytes = load(ref)
                require(bytes.size in 1..ETA_WORKSHOP_IMAGE_BYTES && sha256Hex(bytes) == ref.id) { "A project image changed or could not be read." }
                "  asset $symbol = base64\"${Base64.getEncoder().encodeToString(bytes)}\""
            }
            val insertion = checkNotNull(close).pos
            install = code.substring(0, insertion) + embedded + code.substring(insertion)
        }
        Compiler.compile(install)
    } catch (e: CompileError) {
        throw IllegalArgumentException(if (e.pos < code.length) Source(code).format(e) else e.message)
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
    return EtaWorkshopChecked(code, program, install)
}

internal sealed interface EtaWorkshopReply {
    data class Question(val text: String) : EtaWorkshopReply
    data class Answer(val text: String) : EtaWorkshopReply
    data class Build(val checked: EtaWorkshopChecked, val text: String) : EtaWorkshopReply
}

internal suspend fun etaGenerateWorkshop(reply: suspend (previous: String?, diagnostic: String?) -> String): EtaWorkshopChecked =
    (etaWorkshopReply(dialogue = false, reply = reply) as EtaWorkshopReply.Build).checked

internal suspend fun etaWorkshopReply(
    dialogue: Boolean = true, check: (String) -> EtaWorkshopChecked = { etaCheckWorkshopSource(it) },
    reply: suspend (previous: String?, diagnostic: String?) -> String,
): EtaWorkshopReply {
    var previous: String? = null
    var diagnostic: String? = null
    repeat(2) {
        val answer = reply(previous, diagnostic).trim()
        val matches = workshopBlock.findAll(answer).take(2).toList()
        if (dialogue && matches.isEmpty()) {
            val text = answer.substringAfter(':', "").trim().etaTextPrefix(4096)
            if (text.isNotBlank()) {
                if (answer.startsWith("QUESTION:", ignoreCase = true)) return EtaWorkshopReply.Question(text)
                if (answer.startsWith("REPLY:", ignoreCase = true)) return EtaWorkshopReply.Answer(text)
            }
        }
        val code = if (matches.size == 1) matches.single().groupValues[1].trim() else answer
        try {
            val checked = check(code)
            val summary = matches.singleOrNull()?.let { answer.removeRange(it.range).trim().etaTextPrefix(4096) }.orEmpty()
            return EtaWorkshopReply.Build(checked, summary)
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
    val model: EtaWorkshopModel? = null,
    val messages: List<EtaWorkshopMessage> = emptyList(),
    val pending: Boolean = false,
    val assets: List<EtaWorkshopImageRef> = emptyList(),
    val revisions: List<EtaWorkshopRevision> = emptyList(),
) {
    val fileName get() = "oml-app-$id.owl"
    fun revised(checked: EtaWorkshopChecked) = copy(source = checked.source, title = checked.program.name,
        revisions = if (source.isBlank() || source == checked.source) revisions
        else (revisions + EtaWorkshopRevision(source, title)).takeLast(ETA_WORKSHOP_REVISIONS))
}

internal data class EtaWorkshopRevision(val source: String, val title: String)

internal class EtaWorkshopFiles(private val privateDir: File, private val menu: File, private val mediaStore: EtaPrivateFiles? = null) {
    fun fresh(kind: EtaWorkshopKind) = EtaWorkshopProject(UUID.randomUUID().toString(), kind)

    fun projects(kind: EtaWorkshopKind): List<EtaWorkshopProject> = synchronized(lock) {
        projects().filter { it.kind == kind }
    }

    fun projects(): List<EtaWorkshopProject> = synchronized(lock) {
        privateDir.listFiles { f -> f.extension == "json" && validWorkshopId(f.nameWithoutExtension) }.orEmpty()
            .sortedByDescending(File::lastModified).mapNotNull { read(it.nameWithoutExtension) }
    }

    fun open(id: String): EtaWorkshopProject? = synchronized(lock) { if (validWorkshopId(id)) read(id) else null }

    fun writeImage(id: String, image: EtaWorkshopImage) = synchronized(lock) {
        val key = mediaKey(id, image.ref)
        if (mediaStore != null) {
            if (mediaStore.read(key, ETA_WORKSHOP_IMAGE_BYTES) == null) mediaStore.write(key, image.bytes)
        } else {
            val file = File(privateDir, key)
            if (!file.isFile) writeAtomically(file, image.bytes)
        }
    }

    fun readImage(id: String, ref: EtaWorkshopImageRef): ByteArray = synchronized(lock) {
        val key = mediaKey(id, ref)
        val data = if (mediaStore != null) mediaStore.read(key, ETA_WORKSHOP_IMAGE_BYTES)
            else File(privateDir, key).takeIf { it.isFile && it.length() in 1..ETA_WORKSHOP_IMAGE_BYTES.toLong() }?.readBytes()
        require(data != null && sha256Hex(data) == ref.id) { "A saved project image is missing or damaged." }
        data
    }

    private fun mediaKey(id: String, ref: EtaWorkshopImageRef): String {
        require(validWorkshopId(id) && etaWorkshopImageId(ref.id))
        return "$id-${ref.id}.image"
    }

    fun check(project: EtaWorkshopProject, source: String = project.source): EtaWorkshopChecked =
        etaCheckWorkshopSource(source, project.assets) { readImage(project.id, it) }

    fun restorePrevious(project: EtaWorkshopProject): EtaWorkshopProject = synchronized(lock) {
        val stored = requireNotNull(open(project.id))
        require(stored.source == project.source && stored.revisions == project.revisions) { "The project changed." }
        val previous = requireNotNull(stored.revisions.lastOrNull()) { "No previous draft." }
        val restored = stored.copy(source = previous.source, title = previous.title, revisions = stored.revisions.dropLast(1))
        check(restored)
        save(restored.withMessage(EtaWorkshopMessageKind.Restored))
    }

    fun save(project: EtaWorkshopProject): EtaWorkshopProject = synchronized(lock) {
        require(validWorkshopId(project.id))
        require(project.source.toByteArray(Charsets.UTF_8).size <= ETA_WORKSHOP_SOURCE_LIMIT)
        require(project.messages.size <= ETA_WORKSHOP_MESSAGE_LIMIT)
        val data = JSONObject().put("kind", project.kind.name).put("source", project.source).put("title", project.title)
            .putOpt("published", project.publishedSha).putOpt("model", project.model?.encode()).put("pending", project.pending)
            .put("assets", JSONArray(project.assets.map(EtaWorkshopImageRef::encode)))
            .put("revisions", JSONArray(project.revisions.map { JSONObject().put("source", it.source).put("title", it.title) }))
            .put("timeline", JSONArray(project.messages.map { JSONObject().put("kind", it.kind.name).put("text", it.text)
                .put("images", JSONArray(it.images.map(EtaWorkshopImageRef::encode)))
                .put("projectImages", JSONArray(it.projectImages.map(EtaWorkshopImageRef::encode))) }))
        Versioned.writeFile(File(privateDir, "${project.id}.json"), 1, data)
        project
    }

    fun publish(project: EtaWorkshopProject, reviewedSha: String, beforePublish: () -> Unit = {}): EtaWorkshopProject = synchronized(lock) {
        require(validWorkshopId(project.id))
        val checked = check(project)
        require(checked.sha == reviewedSha) { "The code changed. Open the new preview first." }
        check(read(project.id) == project) { "The project changed. Reopen it before adding it." }
        val dir = menu.toPath()
        check(Files.isDirectory(dir, NOFOLLOW_LINKS)) { "The OWL app folder is not ready." }
        val target = dir.resolve(project.fileName)
        val staged = Files.createTempFile(dir, ".oml-app-", ".tmp")
        try {
            FileOutputStream(staged.toFile()).use { it.write(checked.installSource.toByteArray(Charsets.UTF_8)); it.fd.sync() }
            val previous = project.publishedSha
            if (previous != null) {
                check(Files.isRegularFile(target, NOFOLLOW_LINKS) && Files.size(target) <= ETA_WORKSHOP_INSTALL_LIMIT &&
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
        if (!file.isFile || file.length() > 8L * 1024 * 1024) return null
        val json = Versioned.read(file.readText(), 1) { _, legacy -> legacy } as? JSONObject ?: return null
        val rows = json.optJSONArray("timeline")
        val messages = (0 until minOf(rows?.length() ?: 0, ETA_WORKSHOP_MESSAGE_LIMIT)).mapNotNull { i ->
            val row = rows?.optJSONObject(i) ?: return@mapNotNull null
            val kind = EtaWorkshopMessageKind.entries.firstOrNull { it.name == row.optString("kind") } ?: return@mapNotNull null
            EtaWorkshopMessage(kind, row.optString("text").etaTextPrefix(4096),
                etaWorkshopImageRefs(row.optJSONArray("images"), ETA_ATTACHMENT_IMAGE_COUNT),
                etaWorkshopImageRefs(row.optJSONArray("projectImages"), ETA_WORKSHOP_ASSET_LIMIT))
        }
        val versions = json.optJSONArray("revisions")
        val revisions = (0 until minOf(versions?.length() ?: 0, ETA_WORKSHOP_REVISIONS)).mapNotNull { i ->
            val item = versions?.optJSONObject(i) ?: return@mapNotNull null
            val source = item.optString("source").takeIf { it.isNotBlank() && it.toByteArray(Charsets.UTF_8).size <= ETA_WORKSHOP_SOURCE_LIMIT }
                ?: return@mapNotNull null
            EtaWorkshopRevision(source, item.optString("title"))
        }
        EtaWorkshopProject(id, EtaWorkshopKind.valueOf(json.getString("kind")), json.getString("source"),
            json.optString("title"), json.optString("published").takeIf { it.matches(Regex("[0-9a-f]{64}")) },
            decodeEtaWorkshopModel(json.optJSONObject("model")), messages, json.optBoolean("pending"),
            etaWorkshopImageRefs(json.optJSONArray("assets"), ETA_WORKSHOP_ASSET_LIMIT), revisions)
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
