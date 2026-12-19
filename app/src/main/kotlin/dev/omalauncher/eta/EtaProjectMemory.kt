package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.IOException
import org.json.JSONObject

internal const val ETA_PROJECT_MEMORY_LIMIT = 4_000
internal const val ETA_PROJECT_MEMORY_WORKSPACE_LIMIT = 32
private const val PROJECT_MEMORY_VERSION = 1
private const val PROJECT_MEMORY_FILE_LIMIT = 6 * (ETA_PROJECT_MEMORY_LIMIT + EtaWorkspace.MAX_BYTES) + 256
private val projectMemoryFilename = Regex("project-memory-[0-9a-f]{64}\\.bin")

internal class EtaProjectMemoryFull : IOException("The project memory workspace limit was reached")

internal fun etaProjectMemoryTextValid(text: String): Boolean =
    text.length <= ETA_PROJECT_MEMORY_LIMIT &&
        text.none { it.isISOControl() && it !in "\r\n\t" } &&
        Charsets.UTF_8.newEncoder().canEncode(text) &&
        text.encodeToByteArray().size <= ETA_PROJECT_MEMORY_LIMIT

internal class EtaProjectMemory(private val files: EtaPrivateFiles) {
    fun load(workspace: String): String = files.locked {
        val scope = normalizedProjectWorkspace(workspace)
        val contents = files.read(filename(scope), PROJECT_MEMORY_FILE_LIMIT) ?: return@locked ""
        val data = Versioned.read(contents.decodeToString(throwOnInvalidSequence = true), PROJECT_MEMORY_VERSION) as? JSONObject
            ?: throw IOException("Invalid project memory document")
        if (data.opt("workspace") != scope) throw IOException("Project memory workspace does not match")
        val text = data.opt("text") as? String ?: throw IOException("Invalid project memory text")
        if (text.isBlank() || !etaProjectMemoryTextValid(text)) throw IOException("Invalid project memory text")
        text
    }

    fun save(workspace: String, text: String): Unit = files.locked {
        val scope = normalizedProjectWorkspace(workspace)
        require(etaProjectMemoryTextValid(text)) { "Invalid project memory text" }
        val name = filename(scope)
        if (text.isBlank()) {
            files.delete(name)
            return@locked
        }
        val names = files.names().asSequence().map { it.removeSuffix(".new").removeSuffix(".bak") }
            .filter(projectMemoryFilename::matches).toSet()
        if (name !in names && names.size >= ETA_PROJECT_MEMORY_WORKSPACE_LIMIT) throw EtaProjectMemoryFull()
        val data = JSONObject().put("workspace", scope).put("text", text)
        files.write(name, Versioned.write(PROJECT_MEMORY_VERSION, data).encodeToByteArray())
    }

    fun importNote(name: String, raw: ByteArray) {
        require(raw.size <= PROJECT_MEMORY_FILE_LIMIT)
        val record = Versioned.read(raw.decodeToString(throwOnInvalidSequence = true), PROJECT_MEMORY_VERSION) as JSONObject
        val workspace = normalizedProjectWorkspace(record.get("workspace") as String)
        require(name == filename(workspace))
        val text = record.get("text") as String
        require(text.isNotBlank())
        save(workspace, text)
    }

    private fun filename(scope: String): String = "project-memory-${sha256Hex(scope.encodeToByteArray())}.bin"
}

private fun normalizedProjectWorkspace(workspace: String): String {
    require(EtaWorkspace.valid(workspace)) { "Project memory requires a valid absolute workspace" }
    return workspace.split('/').filter { it.isNotEmpty() && it != "." }.joinToString(separator = "/", prefix = "/")
}
