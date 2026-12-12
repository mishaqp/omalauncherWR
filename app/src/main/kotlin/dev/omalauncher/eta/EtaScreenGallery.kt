package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal data class EtaScreenVersion(
    val name: String, val title: String, val source: String, val at: Long, val sha: String,
) {
    override fun toString() = "EtaScreenVersion(sha=$sha)"
}

internal class EtaScreenGallery(
    private val files: EtaPrivateFiles,
    private val session: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val filename = "$session.json"

    init {
        require(etaConversationIdValid(session))
    }

    fun clear() = files.locked { files.delete(filename) }

    fun capture(name: String, source: String) {
        val version = version(name, source, now()) ?: return
        files.locked { merge(load(), listOf(version)) }
    }

    fun importScreen(directory: File, name: String): String {
        require(allowed(name))
        val selected = EtaOwlFiles(directory, name).read(name)
        val version = requireNotNull(version(name, selected.text, now()))
        files.locked { merge(load(), listOf(version)) }
        return version.sha
    }

    fun entries(history: List<EtaFileUndoEntry> = emptyList()): List<EtaScreenVersion> = files.locked {
        val current = load()
        val known = current.mapTo(mutableSetOf()) { it.sha }
        val missing = history.mapNotNull {
            if (!known.add(etaRecoverySha256(it.after.toByteArray()))) null else version(it.name, it.after, it.at)
        }
        merge(current, missing)
    }

    fun contains(version: EtaScreenVersion) = files.locked { version in load() }

    private fun allowed(name: String) = EtaOwlFiles.validName(name) && name !in EtaOwlFiles.LAUNCHER_SOURCES

    private fun version(name: String, source: String, at: Long): EtaScreenVersion? {
        if (!allowed(name) || source.length > SOURCE_BYTES || !Charsets.UTF_8.newEncoder().canEncode(source)) return null
        val bytes = source.toByteArray()
        if (bytes.size > SOURCE_BYTES) return null
        val face = try {
            Compiler.compile(source)
        } catch (_: CompileError) {
            return null
        }
        if (!face.isFace) return null
        val title = face.name.filterNot(Char::isISOControl).etaTextPrefix(100).ifBlank { name }
        return EtaScreenVersion(name, title, source, at, etaRecoverySha256(bytes))
    }

    private fun merge(current: List<EtaScreenVersion>, incoming: List<EtaScreenVersion>): List<EtaScreenVersion> {
        if (incoming.isEmpty()) return current
        val versions = (incoming.filter { next -> current.none { it.sha == next.sha } } + current)
            .sortedByDescending { it.at }.take(LIMIT)
        if (versions == current) return current
        val items = JSONArray()
        for (row in versions) items.put(JSONObject().put("name", row.name).put("title", row.title).put("at", row.at)
            .put("source", row.source).put("sha", row.sha))
        val data = Versioned.write(1, JSONObject().put("chat", session).put("items", items)).toByteArray()
        require(data.size <= MAX_BYTES)
        files.write(filename, data)
        return versions
    }

    private fun load(): List<EtaScreenVersion> {
        val bytes = files.read(filename, MAX_BYTES) ?: return emptyList()
        val data = Versioned.read(bytes.decodeToString(throwOnInvalidSequence = true), 1) as JSONObject
        require(data.getString("chat") == session)
        val rows = data.getJSONArray("items")
        require(rows.length() <= LIMIT)
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val version = EtaScreenVersion(row.getString("name"), row.getString("title"), row.getString("source"),
                row.getLong("at"), row.getString("sha"))
            val source = version.source.toByteArray()
            require(allowed(version.name) && source.size <= SOURCE_BYTES && etaRecoverySha256(source) == version.sha)
            version
        }.also { require(it.distinctBy(EtaScreenVersion::sha).size == it.size) }
    }

    private companion object {
        const val LIMIT = 24
        const val SOURCE_BYTES = 60 * 1024
        const val MAX_BYTES = LIMIT * (SOURCE_BYTES * 6 + 4096)
    }
}
