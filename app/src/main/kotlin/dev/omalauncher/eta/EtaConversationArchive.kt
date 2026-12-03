package dev.omalauncher.eta

import java.io.IOException
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal class EtaHistoryConflict : IOException("The conversation changed")
internal class EtaHistoryFull : IOException("The conversation storage limit was reached")

internal data class EtaHistorySnapshot(
    val revision: String? = null,
    val messages: List<EtaMessage> = emptyList(),
    val inFlight: Boolean = false,
    val workspace: String? = null,
)
internal data class EtaHistoryCommit(val revision: String?, val conversations: List<EtaConversationSummary>)

internal class EtaConversationArchive(
    private val historyName: String,
    private val read: (String, Int) -> String?,
    private val write: (String, String) -> Unit,
    private val delete: (String) -> Unit,
) {
    private data class Entry(val summary: EtaConversationSummary, val revision: String, val inFlight: Boolean = false, val workspace: String? = null)
    private val indexName = "index-$historyName"

    private companion object {
        val lock = Any()
        val uuid = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        const val ORIGINAL = "original"
        const val BODY_LIMIT = 8 * 1024 * 1024
        const val INDEX_LIMIT = 1024 * 1024
        const val ENCRYPTION_OVERHEAD = 28
        const val CONVERSATION_LIMIT = 512
        const val MAX_ARCHIVED_ATTACHMENTS = 3
    }

    private fun validId(id: String) = id == "legacy" || uuid.matches(id)

    private fun bodyName(entry: Entry): String {
        val id = entry.summary.id
        val original = if (id == "legacy") historyName else "$id-$historyName"
        return if (entry.revision == ORIGINAL) original else "${entry.revision}-$original"
    }

    private fun summary(id: String, messages: List<EtaMessage>) = EtaConversationSummary(
        id,
        messages.firstOrNull { it.role == "user" }?.let(::summaryText).orEmpty().etaTextPrefix(100),
        messages.lastOrNull { it.role in setOf("assistant", "user") && (it.text.isNotBlank() || it.attachmentNames.isNotEmpty()) }
            ?.let(::summaryText).orEmpty().etaTextPrefix(140),
    )

    private fun summaryText(message: EtaMessage) = message.text.trim().ifBlank { message.attachmentNames.joinToString(", ") }

    private fun decodeBody(text: String): List<EtaMessage> {
        val rows = JSONArray(text)
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val provider = EtaProviderId.entries.firstOrNull { it.name == row.optString("provider") }
            val role = row.getString("role")
            val names = if (role == "user") row.optJSONArray("attachment_names")?.let { array ->
                attachmentNames(List(minOf(array.length(), MAX_ARCHIVED_ATTACHMENTS)) { index -> array.optString(index) })
            }.orEmpty() else emptyList()
            EtaMessage(role, row.getString("text"), row.optString("message").ifBlank { null }, provider, names)
        }
    }

    private fun attachmentNames(names: List<String>) = names.asSequence()
        .map { name -> name.filterNot { it.isISOControl() }.trim().etaTextPrefix(96) }
        .filter(String::isNotBlank).take(MAX_ARCHIVED_ATTACHMENTS).toList()

    private fun index(): List<Entry> {
        val text = read(indexName, INDEX_LIMIT)
        if (text == null) {
            val messages = read(historyName, BODY_LIMIT)?.let(::decodeBody).orEmpty()
            return if (messages.isEmpty()) emptyList() else listOf(Entry(summary("legacy", messages), ORIGINAL))
        }
        val rows = JSONArray(text)
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val id = row.getString("id")
            val revision = row.optString("revision", ORIGINAL)
            require(validId(id) && (revision == ORIGINAL || uuid.matches(revision)))
            val workspace = (row.opt("arch_workspace") as? String)?.takeIf(EtaWorkspace::valid)
            Entry(EtaConversationSummary(id, row.getString("title"), row.getString("preview")), revision, row.optBoolean("in_flight", false), workspace)
        }
    }

    fun conversations(): List<EtaConversationSummary> = synchronized(lock) { index().map { it.summary } }

    fun history(id: String): EtaHistorySnapshot = synchronized(lock) {
        require(validId(id))
        val entry = index().firstOrNull { it.summary.id == id } ?: return@synchronized EtaHistorySnapshot()
        val body = read(bodyName(entry), BODY_LIMIT) ?: throw IOException("Missing Eta conversation")
        EtaHistorySnapshot(entry.revision, decodeBody(body), entry.inFlight, entry.workspace)
    }

    fun checkRevision(id: String, expected: String?) = synchronized(lock) {
        require(validId(id))
        if (index().firstOrNull { it.summary.id == id }?.revision != expected) throw EtaHistoryConflict()
    }

    fun finishRun(id: String, expected: String?): Boolean = synchronized(lock) {
        require(validId(id))
        if (expected == null) return@synchronized false
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: return@synchronized false
        if (entry.revision != expected) return@synchronized false
        if (entry.inFlight) {
            val finished = entries.map { if (it.summary.id == id) it.copy(inFlight = false) else it }
            write(indexName, encodeIndex(finished))
        }
        true
    }

    fun setWorkspace(id: String, expected: String?, path: String?) = synchronized(lock) {
        require(validId(id) && (path == null || EtaWorkspace.valid(path)))
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
        if (entry.revision != expected) throw EtaHistoryConflict()
        if (entry.workspace != path) {
            write(indexName, encodeIndex(entries.map { if (it.summary.id == id) it.copy(workspace = path) else it }))
        }
    }

    fun save(id: String, expected: String?, messages: List<EtaMessage>, inFlight: Boolean = false,
        initialWorkspace: String? = null): EtaHistoryCommit = synchronized(lock) {
        require(validId(id))
        require(initialWorkspace == null || EtaWorkspace.valid(initialWorkspace))
        val entries = index()
        val old = entries.firstOrNull { it.summary.id == id }
        if (old?.revision != expected) throw EtaHistoryConflict()
        val remaining = entries.filter { it.summary.id != id }
        val fresh = if (messages.isEmpty()) null else {
            if (remaining.size >= CONVERSATION_LIMIT) throw EtaHistoryFull()
            Entry(summary(id, messages), UUID.randomUUID().toString(), inFlight,
                if (old == null) initialWorkspace else old.workspace)
        }
        val next = listOfNotNull(fresh) + remaining
        val newIndex = encodeIndex(next)
        if (fresh != null) {
            val body = JSONArray(messages.map { message ->
                JSONObject().put("role", message.role).put("text", message.text)
                    .put("message", message.providerMessage).put("provider", message.providerOrigin?.name)
                    .also { row ->
                        if (message.role == "user" && message.attachmentNames.isNotEmpty()) {
                            row.put("attachment_names", JSONArray(attachmentNames(message.attachmentNames)))
                        }
                    }
            }).toString()
            ensureFits(body, BODY_LIMIT)
            write(bodyName(fresh), body)
        }
        try {
            write(indexName, newIndex)
        } catch (failure: Exception) {
            if (fresh != null) runCatching { delete(bodyName(fresh)) }
            throw failure
        }
        if (old != null) runCatching { delete(bodyName(old)) }
        EtaHistoryCommit(fresh?.revision, next.map { it.summary })
    }

    private fun encodeIndex(entries: List<Entry>): String {
        val records = entries.map { entry ->
            JSONObject().put("id", entry.summary.id).put("title", entry.summary.title)
                .put("preview", entry.summary.preview).put("revision", entry.revision)
                .apply { if (entry.inFlight) put("in_flight", true) }
                .put("arch_workspace", entry.workspace)
        }
        return JSONArray(records).toString().also { ensureFits(it, INDEX_LIMIT) }
    }

    private fun ensureFits(text: String, limit: Int) {
        if (text.length > limit - ENCRYPTION_OVERHEAD || text.encodeToByteArray().size > limit - ENCRYPTION_OVERHEAD) {
            throw EtaHistoryFull()
        }
    }
}
