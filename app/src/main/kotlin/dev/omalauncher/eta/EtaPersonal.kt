package dev.omalauncher.eta

import dev.omalauncher.Runtime
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

internal fun etaPersonalOwner(model: EtaChatModel): String {
    val account = model.config?.conversationKey.etaRecipient()
    val console = model.consoleAgent
    return when {
        console != null -> "console:${console.name}:${account.orEmpty()}"
        account != null -> account
        model.profileMissing -> "unbound:${model.sessionId}"
        else -> "offline"
    }
}

internal fun etaDesktopNoteKey(screen: String, pageId: String?, face: String?) =
    (pageId ?: face)?.let { "$screen/$it" }.orEmpty()

internal fun etaPersonalDesktop(runtime: Runtime): String {
    val engine = runtime.widgets
    val page = engine.activePage
    val id = engine.layout.pageIds()[page]
    val face = if (id == null) engine.itemsOn(page).firstOrNull { it.isFace }?.key else null
    return etaDesktopNoteKey(engine.layout.screen.key, id, face)
}

internal fun etaPersonalSaveDesktop(runtime: Runtime): String {
    val engine = runtime.widgets
    val page = engine.activePage
    check(engine.loaded && page in engine.pages)
    if (etaPersonalDesktop(runtime).isEmpty()) {
        engine.layout.setPageIds(engine.layout.pageIds() + (page to UUID.randomUUID().toString()))
    }
    return etaPersonalDesktop(runtime).also { check(it.isNotBlank()) }
}

internal fun etaPersonalDigest(owner: String) = sha256Hex(owner.toByteArray()).take(32)

private fun personalFiles(store: EtaChatStore, owner: String) = store.privateFiles("personal-" + etaPersonalDigest(owner))

private fun projectFiles(store: EtaChatStore, owner: String) = store.privateFiles("projects-" + etaPersonalDigest(owner))

internal fun etaProjectNotes(store: EtaChatStore, model: EtaChatModel) = EtaProjectMemory(projectFiles(store, etaPersonalOwner(model)))

internal fun etaPersonalContext(store: EtaChatStore, owner: String, desk: String, project: String): String =
    etaPersonalLibrary(store, owner).context(desk, project)

internal fun etaPersonalLibrary(store: EtaChatStore, owner: String) =
    EtaPersonalLibrary(personalFiles(store, owner), projectFiles(store, owner))

internal enum class EtaNoteScope { User, Workspace, Project }

internal class EtaPersonalLibrary(private val files: EtaPrivateFiles, projects: EtaPrivateFiles) {
    private val personal = EtaProjectMemory(files)
    private val notes = EtaProjectMemory(projects)
    val commands = EtaSavedCommands(files)

    private fun location(scope: EtaNoteScope, desk: String, project: String): Pair<EtaProjectMemory, String> =
        when (scope) {
            EtaNoteScope.User -> personal to "/user"
            EtaNoteScope.Workspace -> personal to "/desk/" + etaPersonalDigest(desk)
            EtaNoteScope.Project -> notes to project
        }

    fun read(scope: EtaNoteScope, desk: String, project: String): String {
        if (scope == EtaNoteScope.Workspace && desk.isBlank()) return ""
        val (storage, key) = location(scope, desk, project)
        return storage.load(key)
    }

    fun update(scope: EtaNoteScope, desk: String, project: String, expected: String, text: String) = files.locked {
        require(scope != EtaNoteScope.Workspace || desk.isNotBlank())
        val (storage, key) = location(scope, desk, project)
        if (storage.load(key) != expected) throw EtaPersonalConflict()
        storage.save(key, text)
    }

    fun context(desk: String, project: String): String = files.locked {
        val seen = mutableSetOf<String>()
        val layers = EtaNoteScope.entries.mapNotNull { scope ->
            val text = read(scope, desk, project).trim()
            if (text.isEmpty() || !seen.add(text)) null else scope to text
        }
        if (layers.singleOrNull()?.first == EtaNoteScope.Project) return@locked layers.single().second
        layers.joinToString("\n") { (scope, value) -> "[${scope.name}] $value" }
    }
}

internal class EtaPersonalConflict : IOException()

internal const val ETA_SAVED_COMMAND_LIMIT = 48
internal const val ETA_COMMAND_TITLE_LIMIT = 64
private const val COMMANDS_VERSION = 1
private const val COMMANDS_FILENAME = "commands.bin"
private const val COMMANDS_MAX_BYTES = 2 * 1024 * 1024

internal fun etaScenarioIdValid(id: String): Boolean =
    id.length == 36 && runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

internal data class EtaSavedCommand(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val body: String = "",
    val favorite: Boolean = false,
    val local: Boolean = false,
    val template: Boolean = false,
) {
    val valid get() = etaScenarioIdValid(id) && title.isNotBlank() && title.length <= ETA_COMMAND_TITLE_LIMIT &&
        title.none(Char::isISOControl) && body.isNotBlank() && etaProjectMemoryTextValid(body) && etaProjectMemoryTextValid(title) &&
        (!template || !local && etaRecipeFields(body).isNotEmpty())

    override fun toString() = "EtaSavedCommand(local=$local, favorite=$favorite)"

    fun encode(): JSONObject {
        require(valid)
        return JSONObject().put("id", id).put("title", title).put("body", body).put("favorite", favorite).put("local", local)
            .apply { if (template) put("template", true) }
    }

    companion object {
        fun read(row: JSONObject): EtaSavedCommand {
            val command = EtaSavedCommand(
                row.get("id") as String,
                row.get("title") as String,
                row.get("body") as String,
                row.get("favorite") as Boolean,
                row.get("local") as Boolean,
                if (row.has("template")) row.get("template") as Boolean else false,
            )
            require(command.valid)
            return command
        }
    }
}

internal class EtaSavedCommands(private val files: EtaPrivateFiles) {
    fun list(): List<EtaSavedCommand> = files.locked {
        val raw = files.read(COMMANDS_FILENAME, COMMANDS_MAX_BYTES) ?: return@locked emptyList()
        decode(raw)
    }

    fun decode(raw: ByteArray): List<EtaSavedCommand> {
        require(raw.size <= COMMANDS_MAX_BYTES)
        val rows = Versioned.read(raw.decodeToString(throwOnInvalidSequence = true), COMMANDS_VERSION) as? JSONArray
            ?: throw IOException("Invalid command library")
        require(rows.length() <= ETA_SAVED_COMMAND_LIMIT)
        val items = List(rows.length()) { EtaSavedCommand.read(rows.getJSONObject(it)) }
        require(items.distinctBy { it.id }.size == items.size)
        return items.sortedByDescending { it.favorite }
    }

    fun importMissing(existing: List<EtaSavedCommand>, data: ByteArray) {
        val merged = (existing + decode(data)).distinctBy { it.id }
        require(merged.size <= ETA_SAVED_COMMAND_LIMIT)
        if (merged.size > existing.size) {
            val raw = Versioned.write(COMMANDS_VERSION, JSONArray(merged.map { it.encode() })).toByteArray()
            require(raw.size <= COMMANDS_MAX_BYTES)
            files.write(COMMANDS_FILENAME, raw)
        }
    }

    fun requireCurrent(expected: EtaSavedCommand) {
        if (list().none { it == expected }) throw EtaPersonalConflict()
    }

    fun replace(expected: EtaSavedCommand?, next: EtaSavedCommand?): List<EtaSavedCommand> = files.locked {
        val id = requireNotNull(expected?.id ?: next?.id)
        require(next == null || next.id == id && next.valid)
        val current = list()
        if (current.find { it.id == id } != expected) throw EtaPersonalConflict()
        val updated = current.filterNot { it.id == id }.toMutableList()
        if (next != null) updated.add(0, next)
        require(updated.size <= ETA_SAVED_COMMAND_LIMIT)
        if (updated.isEmpty()) {
            files.delete(COMMANDS_FILENAME)
        } else {
            val rows = JSONArray()
            updated.forEach { rows.put(it.encode()) }
            val raw = Versioned.write(COMMANDS_VERSION, rows).encodeToByteArray()
            require(raw.size <= COMMANDS_MAX_BYTES)
            files.write(COMMANDS_FILENAME, raw)
        }
        updated.sortedByDescending { it.favorite }
    }
}
