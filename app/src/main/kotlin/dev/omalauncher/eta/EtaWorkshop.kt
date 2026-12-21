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
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Base64
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaWorkshopKind { Program, Game, Widget }

internal const val ETA_WORKSHOP_DIR = "eta-workshop"
internal const val ETA_WORKSHOP_MEDIA = "workshop-media-v1"
internal const val ETA_WORKSHOP_SOURCE_LIMIT = 44 * 1024
internal const val ETA_WORKSHOP_MESSAGE_LIMIT = 256
private const val PROJECT_LIMIT = 8 * 1024 * 1024
private val workshopSha = Regex("[0-9a-f]{64}")
private val workshopBlock = Regex("(?ms)^```(?:owl)?[ \\t]*\\r?\\n(.*?)^```[ \\t]*$")
private val barProperty = Regex("""bar\s*:""")

internal data class EtaWorkshopChecked(
    val source: String, val program: Program, val installSource: String = source, val checks: EtaWorkshopProbeReport? = null,
) {
    val sha: String = sha256Hex(installSource.toByteArray(Charsets.UTF_8))
}

internal fun etaCheckWorkshopSource(
    source: String, assets: List<EtaWorkshopImageRef> = emptyList(), load: (EtaWorkshopImageRef) -> ByteArray = { error("No resource storage") },
): EtaWorkshopChecked = etaCheckWorkshopSource(source, assets, EtaWorkshopKind.Program, load)

internal fun etaCheckWorkshopSource(
    source: String, assets: List<EtaWorkshopImageRef> = emptyList(), kind: EtaWorkshopKind,
    load: (EtaWorkshopImageRef) -> ByteArray = { error("No resource storage") },
): EtaWorkshopChecked {
    val code = source.trim()
    val expected = if (kind == EtaWorkshopKind.Widget) OwlKind.Widget else OwlKind.App
    require(code.isNotEmpty() && code.length <= ETA_WORKSHOP_SOURCE_LIMIT && Charsets.UTF_8.newEncoder().canEncode(code) &&
        code.toByteArray().size <= ETA_WORKSHOP_SOURCE_LIMIT) { "Return one complete UTF-8 ${expected.word} under 44 KiB." }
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
            require(tokens.firstOrNull()?.isId(expected.word) == true && close?.isP("}") == true) { "Use one complete OWL ${expected.word} block." }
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
        val unknownProperty = e.message.orEmpty().let { it.startsWith("an app only takes ") || it.startsWith("unknown widget property ") }
        if (unknownProperty && e.pos in code.indices && barProperty.matchesAt(code, e.pos)) {
            val hint = CompileError("Only a panel can style the launcher prompt bar with bar (OWL 35). Use nodes inside your ${expected.word} for its own controls.", e.pos)
            throw IllegalArgumentException(Source(code).format(hint))
        }
        throw IllegalArgumentException(if (e.pos <= code.length) Source(code).format(e) else e.message)
    }
    require(program.kind == expected) { "This project needs an OWL ${expected.word} declaration. The supplied file declares ${program.kind.word}." }
    if (expected == OwlKind.Widget) {
        require(program.level in 1..Compiler.LEVEL) { "Use an OWL level between 1 and ${Compiler.LEVEL}." }
        program.size?.let { size ->
            require(program.minSize.first <= size.first && program.minSize.second <= size.second) {
                "Use a minSize no larger than the widget size in either dimension."
            }
        }
        require(program.lock == null) { "Keep home screen navigation available. Remove lock from the widget." }
        require(program.globals.none { it is Global.State && it.secret }) { "Use only local widget state without secrets." }
        validateEtaVisualProgram(program, code)
        return EtaWorkshopChecked(code, program, install)
    }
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
    throw IllegalArgumentException(diagnostic ?: "No valid OWL source was returned.")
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
    val contextStart: Int = 0,
    val usage: EtaWorkshopUsage = EtaWorkshopUsage(),
    val installed: EtaWorkshopOrigin? = null,
) {
    init {
        require(installed == null || kind == EtaWorkshopKind.Widget && publishedSha != null && workshopSha.matches(publishedSha))
    }

    val fileName get() = installed?.fileName ?: if (kind == EtaWorkshopKind.Widget) "oml-widget-$id.owl" else "oml-app-$id.owl"
    fun forModel(next: EtaWorkshopModel): EtaWorkshopProject {
        val same = when {
            model is EtaWorkshopModel.Api && next is EtaWorkshopModel.Api ->
                model.key == next.key || model.key.etaRecipient()?.let { it == next.key.etaRecipient() } == true
            model is EtaWorkshopModel.Console && next is EtaWorkshopModel.Console -> model.agent == next.agent
            else -> false
        }
        return copy(model = next, contextStart = if (same) contextStart else messages.size)
    }

    fun revised(checked: EtaWorkshopChecked): EtaWorkshopProject {
        val history = if (source.isBlank() || source == checked.source) revisions else revisions + EtaWorkshopRevision(source, title)
        return copy(source = checked.source, title = checked.program.name,
            revisions = installed?.retainOriginal(history, checked.source) ?: history.takeLast(ETA_WORKSHOP_REVISIONS))
    }

    fun encode(): JSONObject = JSONObject().put("kind", kind.name).put("source", source).put("title", title)
        .putOpt("published", publishedSha).putOpt("model", model?.encode()).put("pending", pending)
        .putOpt("contextStart", contextStart.takeIf { it > 0 })
        .putOpt("usage", usage.encode())
        .putOpt("installed", installed?.encode())
        .put("assets", JSONArray(assets.map(EtaWorkshopImageRef::encode)))
        .put("revisions", JSONArray(revisions.map { JSONObject().put("source", it.source).put("title", it.title) }))
        .put("timeline", JSONArray(messages.map { JSONObject().put("kind", it.kind.name).put("text", it.text)
            .put("images", JSONArray(it.images.map(EtaWorkshopImageRef::encode)))
            .put("projectImages", JSONArray(it.projectImages.map(EtaWorkshopImageRef::encode))) }))

    companion object {
        fun decode(id: String, data: JSONObject): EtaWorkshopProject {
            val rows = data.optJSONArray("timeline")
            val messages = (0 until minOf(rows?.length() ?: 0, ETA_WORKSHOP_MESSAGE_LIMIT)).mapNotNull { i ->
                val row = rows?.optJSONObject(i) ?: return@mapNotNull null
                val kind = EtaWorkshopMessageKind.entries.firstOrNull { it.name == row.optString("kind") } ?: return@mapNotNull null
                EtaWorkshopMessage(kind, row.optString("text").etaTextPrefix(4096),
                    etaWorkshopImageRefs(row.optJSONArray("images"), ETA_ATTACHMENT_IMAGE_COUNT),
                    etaWorkshopImageRefs(row.optJSONArray("projectImages"), ETA_WORKSHOP_ASSET_LIMIT))
            }
            val versions = data.optJSONArray("revisions")
            val revisions = (0 until minOf(versions?.length() ?: 0, ETA_WORKSHOP_REVISIONS)).mapNotNull { i ->
                val item = versions?.optJSONObject(i) ?: return@mapNotNull null
                val source = item.optString("source").takeIf { it.isNotBlank() && it.toByteArray(Charsets.UTF_8).size <= ETA_WORKSHOP_SOURCE_LIMIT }
                    ?: return@mapNotNull null
                EtaWorkshopRevision(source, item.optString("title"))
            }
            return EtaWorkshopProject(id, EtaWorkshopKind.valueOf(data.getString("kind")), data.getString("source"),
                data.optString("title"), data.optString("published").takeIf(workshopSha::matches),
                decodeEtaWorkshopModel(data.optJSONObject("model")), messages, data.optBoolean("pending"),
                etaWorkshopImageRefs(data.optJSONArray("assets"), ETA_WORKSHOP_ASSET_LIMIT), revisions,
                data.optInt("contextStart").takeIf { it in 0..messages.size } ?: messages.size,
                EtaWorkshopUsage.decode(data.optJSONObject("usage")),
                if (data.has("installed")) data.getJSONObject("installed").let {
                    EtaWorkshopOrigin(it.getString("file"), it.getString("original"))
                } else null)
        }
    }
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

    fun importInstalled(widget: EtaWorkshopInstalled): EtaWorkshopProject = synchronized(lock) {
        val origin = EtaWorkshopOrigin(widget.fileName, widget.read(menu))
        val draft = fresh(EtaWorkshopKind.Widget)
        val checked = check(draft, origin.original)
        save(draft.revised(checked).copy(installed = origin, publishedSha = widget.sha))
    }

    fun readDraft(id: String): String = synchronized(lock) {
        require(validWorkshopId(id))
        val name = "$id.draft"
        val bytes = if (mediaStore != null) mediaStore.read(name, DRAFT_LIMIT) else {
            val file = File(privateDir, name)
            if (Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() <= DRAFT_LIMIT) file.readBytes() else null
        }
        if (bytes == null) return@synchronized ""
        requireNotNull(Versioned.read(bytes.decodeToString(), 1) as? String).etaTextPrefix(4096)
    }

    fun writeDraft(id: String, text: String) = synchronized(lock) {
        require(validWorkshopId(id) && text.length <= 4096)
        val name = "$id.draft"
        if (text.isEmpty()) {
            if (mediaStore != null) mediaStore.delete(name) else Files.deleteIfExists(File(privateDir, name).toPath())
        } else {
            val bytes = Versioned.write(1, text).toByteArray()
            if (mediaStore != null) mediaStore.write(name, bytes) else writeAtomically(File(privateDir, name), bytes)
        }
        Unit
    }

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

    fun check(project: EtaWorkshopProject, source: String = project.source): EtaWorkshopChecked {
        val checked = etaCheckWorkshopSource(source, project.assets, project.kind) { readImage(project.id, it) }
        val original = project.installed?.original
        return if (original != null && checked.source == original.trim()) checked.copy(installSource = original) else checked
    }

    fun restorePrevious(project: EtaWorkshopProject) = restoreRevision(project, project.revisions.lastIndex)

    fun restoreRevision(project: EtaWorkshopProject, index: Int): EtaWorkshopProject = synchronized(lock) {
        val stored = requireNotNull(open(project.id))
        require(stored.source == project.source && stored.revisions == project.revisions && stored.kind == project.kind &&
            stored.publishedSha == project.publishedSha && stored.installed == project.installed &&
            stored.assets == project.assets) { "The project changed. Reopen its history." }
        val selected = requireNotNull(stored.revisions.getOrNull(index)) { "That draft is no longer available." }
        val checked = check(stored, selected.source)
        val remaining = stored.revisions.toMutableList().apply { removeAt(index) }
        val restored = stored.copy(revisions = remaining, pending = false).revised(checked)
        save(restored.withMessage(EtaWorkshopMessageKind.Restored))
    }

    fun save(project: EtaWorkshopProject): EtaWorkshopProject = synchronized(lock) {
        require(validWorkshopId(project.id))
        require(project.source.toByteArray().size <= ETA_WORKSHOP_SOURCE_LIMIT)
        require(project.messages.size <= ETA_WORKSHOP_MESSAGE_LIMIT && project.revisions.size <= ETA_WORKSHOP_REVISIONS)
        val bytes = Versioned.write(2, project.encode()).toByteArray()
        require(bytes.size <= PROJECT_LIMIT) { "The project exceeds the workshop storage limit." }
        writeAtomically(File(privateDir, "${project.id}.json"), bytes)
        project
    }

    fun checkUpdate(project: EtaWorkshopProject, checked: EtaWorkshopChecked) {
        require(validWorkshopId(project.id))
        EtaWorkshopTarget(menu, project).checkUpdate(checked)
    }

    fun publish(project: EtaWorkshopProject, reviewedSha: String, beforePublish: () -> Unit = {}): EtaWorkshopProject =
        publishReversible(project, reviewedSha, beforePublish).project

    fun publishReversible(project: EtaWorkshopProject, reviewedSha: String, beforePublish: () -> Unit = {}): EtaWorkshopPublish =
        synchronized(lock) {
            require(validWorkshopId(project.id))
            val checked = check(project)
            require(checked.sha == reviewedSha) { "The code changed. Open the new preview first." }
            fun requireProject(expected: EtaWorkshopProject) {
                check(read(project.id) == expected) { "The project changed. Reopen the preview." }
            }
            requireProject(project)
            val target = EtaWorkshopTarget(menu, project)
            val previous = target.checkUpdate(checked)
            val published = project.copy(publishedSha = checked.sha)
            val stamp = target.install(checked.installSource.toByteArray(), project.publishedSha) {
                beforePublish()
                requireProject(project)
            }
            fun restoreSource() = target.restore(previous, checked.sha, stamp)
            try {
                save(published)
            } catch (failure: Exception) {
                runCatching { restoreSource() }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
            EtaWorkshopPublish(published, stamp, requireCurrent = {
                synchronized(lock) {
                    requireProject(published)
                    target.requireCurrent(checked.sha, stamp)
                }
            }, rollback = {
                synchronized(lock) {
                    requireProject(published)
                    restoreSource()
                    save(project)
                }
            })
        }

    private fun read(id: String): EtaWorkshopProject? = runCatching {
        val file = File(privateDir, "$id.json")
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() > PROJECT_LIMIT) return null
        val json = Versioned.read(file.readText(), 2) { from, legacy ->
            if (from == 1 && legacy is JSONObject) {
                legacy.remove("usage")
                legacy.remove("installed")
            }
            legacy
        } as? JSONObject ?: return null
        EtaWorkshopProject.decode(id, json)
    }.getOrNull()

    private companion object {
        const val DRAFT_LIMIT = 32 * 1024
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

    private fun versions(doc: String, cap: Int): String {
        if (doc.length <= cap) return doc
        val intro = doc.substringBefore("\n- **").trimEnd() + "\n\n…"
        val recent = doc.indexOf("\n- **", doc.length - cap + intro.length)
        return if (recent < 0) doc.take(cap) else intro + doc.substring(recent)
    }

    fun supplement(pages: List<String>): String = pages.filter(indexed::contains).distinct().take(2).joinToString("\n\n") { page ->
        val doc = read("widgets/docs/$page.md")
        val text = if (page == "versions") versions(doc, 5500) else doc.take(5500)
        "--- $page.md (bundled OWL ${Compiler.LEVEL}) ---\n$text"
    }

    fun context(kind: EtaWorkshopKind, request: String, diagnostic: String): String {
        val primary = if (kind == EtaWorkshopKind.Widget) "nodes" else "apps"
        val base = listOf("declarations", "nodes", "handlers", "expressions")
        val terms = (request + " " + diagnostic).lowercase()
        val extra = buildList {
            if (kind == EtaWorkshopKind.Game || listOf("canvas", "рису", "спрайт", "3d", "frame").any(terms::contains)) add("drawing")
            if (listOf("android", "музык", "music", "батар", "battery", "motion", "media", "датчик").any(terms::contains)) add("android")
            if (kind == EtaWorkshopKind.Widget && listOf("screen", "expand", "экран").any(terms::contains)) add("screens")
            if (diagnostic.isNotBlank() || "versions.md" in terms || Regex("""\bowl\s*:?\s*\d+\b""").containsMatchIn(terms)) add("versions")
        }
        return buildString {
            appendLine("Bundled OWL documentation, compiler level ${Compiler.LEVEL}.")
            appendLine("Available pages: ${indexed.joinToString { "$it.md" }}.")
            if (kind == EtaWorkshopKind.Widget) {
                appendLine("Home tile properties from widgets/README.md")
                read("widgets/README.md").lineSequence().map(String::trim)
                    .filter { it.startsWith("size:") || it.startsWith("minSize:") }.take(2).forEach { appendLine(it) }
                appendLine("The launcher places this widget. Leave page and order to the user.")
            }
            val words = Regex("[A-Za-z][A-Za-z0-9_]{2,}").findAll(terms).map { it.value }.toSet() -
                setOf("the", "from", "with", "this", "when", "what", "that", "source")
            for (page in (listOf(primary) + extra + base).distinct()) {
                val doc = read("widgets/docs/$page.md")
                val cap = when (page) { primary -> 5400; in extra -> 3550; else -> 2700 }
                val sections = doc.split(Regex("(?m)(?=^#{1,4}\\s)"))
                val selected = if (page == "versions") versions(doc, cap) else if (doc.length <= cap || page == "apps") doc.take(cap) else {
                    val related = sections.drop(1).sortedByDescending { s ->
                        if (page == primary && s.startsWith("## The tile's size")) Int.MAX_VALUE
                        else words.count { it in s.lowercase() }
                    }
                    (listOf(doc.take(850)) + related.take(4).map { it.take(1000) }).joinToString("\n\n").take(cap)
                }
                if (length + selected.length > 23_000) break
                appendLine("\n--- $page.md ---")
                appendLine(selected)
            }
        }
    }
}
