package dev.omalauncher.eta

import java.io.IOException
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal class EtaHistoryConflict : IOException("The conversation changed")
internal class EtaHistoryFull : IOException("The conversation storage limit was reached")

internal data class EtaLocalChat(
    val threadId: String? = null,
    val agent: EtaConsoleAgent = EtaConsoleAgent.Codex,
    val restoreCliPermissions: Boolean = false,
    val fullArchAccess: Boolean = false,
    val settings: EtaConsoleSettings = EtaConsoleSettings(),
) {
    init { require(threadId == null || agent.validThreadId(threadId)) }
}

internal data class EtaSavedStep(val label: String, val completed: Boolean)

internal fun EtaSavedStep.bounded(): EtaSavedStep? {
    val text = buildString {
        for (point in label.etaTextPrefix(96).codePoints().toArray()) {
            val type = Character.getType(point)
            if (point == '\n'.code || point == '\r'.code || type == Character.LINE_SEPARATOR.toInt() || type == Character.PARAGRAPH_SEPARATOR.toInt()) break
            if (!Character.isISOControl(point) && type != Character.FORMAT.toInt() && type != Character.SURROGATE.toInt()) appendCodePoint(point)
        }
    }.trim()
    return if (text.isEmpty()) null else copy(label = text)
}

internal data class EtaHistorySnapshot(
    val revision: String? = null,
    val messages: List<EtaMessage> = emptyList(),
    val inFlight: Boolean = false,
    val workspace: String? = null,
    val localCodex: EtaLocalChat? = null,
    val lastStep: EtaSavedStep? = null,
)
internal data class EtaHistoryCommit(val revision: String?, val conversations: List<EtaConversationSummary>)

internal class EtaConversationArchive(
    private val historyName: String,
    private val read: (String, Int) -> String?,
    private val write: (String, String) -> Unit,
    private val delete: (String) -> Unit,
) {
    private data class ImageReference(val slot: Int, val rank: Int)
    private data class Entry(val summary: EtaConversationSummary, val revision: String, val inFlight: Boolean = false,
        val workspace: String? = null, val reference: ImageReference? = null, val localCodex: JSONObject? = null, val lastStep: EtaSavedStep? = null)

    private var imageSlotsClean = false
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
        const val REFERENCE_LIMIT = 6
    }

    private fun validId(id: String) = id == "legacy" || uuid.matches(id)

    private fun bodyName(entry: Entry): String {
        val id = entry.summary.id
        val original = if (id == "legacy") historyName else "$id-$historyName"
        return if (entry.revision == ORIGINAL) original else "${entry.revision}-$original"
    }

    private fun summary(id: String, messages: List<EtaMessage>, pinned: Boolean = false) = EtaConversationSummary(
        id,
        messages.firstOrNull { it.role == "user" }?.let(::summaryText).orEmpty().etaTextPrefix(100),
        messages.lastOrNull { it.role in setOf("assistant", "user") && (it.text.isNotBlank() || it.attachmentNames.isNotEmpty()) }
            ?.let(::summaryText).orEmpty().etaTextPrefix(140),
        pinned,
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
            val images = if (role == "user") row.optJSONArray("image_attachment_names")?.let { array ->
                attachmentNames(List(minOf(array.length(), MAX_ARCHIVED_ATTACHMENTS)) { index -> array.optString(index) })
            }.orEmpty().filter { it in names } else emptyList()
            EtaMessage(role, row.getString("text"), row.optString("message").ifBlank { null }, provider, names, images,
                role == "user" && row.optBoolean("recovery_continuation"), role == "user" && row.optBoolean("live_clarification"),
                row.optString("image_set").takeIf { images.isNotEmpty() && uuid.matches(it) })
        }
    }

    private fun attachmentNames(names: List<String>) = names.asSequence()
        .map { name -> name.filterNot { it.isISOControl() }.trim().etaTextPrefix(96) }
        .filter(String::isNotBlank).take(MAX_ARCHIVED_ATTACHMENTS).toList()

    private fun index(): List<Entry> = readIndex().also { if (!imageSlotsClean) cleanImageSlots(it) }

    private fun readIndex(): List<Entry> {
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
            val reference = row.optJSONObject("image_reference")?.let {
                val slot = it.getInt("slot")
                val rank = it.getInt("rank")
                require(slot in 0..REFERENCE_LIMIT && rank in 0 until REFERENCE_LIMIT)
                ImageReference(slot, rank)
            }
            val lastStep = row.optJSONObject("last_step")?.let {
                val label = it.opt("label") as? String ?: return@let null
                val completed = it.opt("completed") as? Boolean ?: return@let null
                EtaSavedStep(label, completed).bounded()
            }
            Entry(EtaConversationSummary(id, row.getString("title"), row.getString("preview"), row.optBoolean("pinned")), revision,
                row.optBoolean("in_flight", false), workspace, reference, row.optJSONObject("local_codex"), lastStep)
        }
    }

    fun conversations(): List<EtaConversationSummary> = synchronized(lock) { index().map { it.summary } }

    fun setPinned(id: String, pinned: Boolean): List<EtaConversationSummary> = synchronized(lock) {
        require(validId(id))
        val entries = index()
        val next = entries.map { entry ->
            if (entry.summary.id == id) entry.copy(summary = entry.summary.copy(pinned = pinned)) else entry
        }
        if (next != entries) write(indexName, encodeIndex(next))
        next.map { it.summary }
    }

    fun history(id: String): EtaHistorySnapshot = synchronized(lock) {
        require(validId(id))
        val entry = index().firstOrNull { it.summary.id == id } ?: return@synchronized EtaHistorySnapshot()
        val body = read(bodyName(entry), BODY_LIMIT) ?: throw IOException("Missing Eta conversation")
        EtaHistorySnapshot(entry.revision, decodeBody(body), entry.inFlight, entry.workspace, decodeLocalChat(entry.localCodex), entry.lastStep)
    }

    fun reference(id: String): List<EtaAttachment.Image> = synchronized(lock) {
        require(validId(id))
        val ref = index().firstOrNull { it.summary.id == id }?.reference ?: return@synchronized emptyList()
        val contents = read(imageName(ref.slot), EtaReferenceImages.FILE_LIMIT) ?: return@synchronized emptyList()
        EtaReferenceImages.decode(id, contents)
    }

    fun sentImages(id: String, setId: String): List<EtaAttachment.Image> = synchronized(lock) {
        require(validId(id) && uuid.matches(setId))
        val contents = read(sentImageName(id, setId), EtaReferenceImages.FILE_LIMIT) ?: return@synchronized emptyList()
        EtaReferenceImages.decode(id, contents)
    }

    private fun sentImageName(id: String, setId: String) = "sent-$id-$setId-$historyName"

    fun replaceReference(id: String, expectedRevision: String?, references: List<EtaAttachment.Image>) = synchronized(lock) {
        require(validId(id))
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
        if (entry.revision != expectedRevision) throw EtaHistoryConflict()
        if (entry.reference != null || references.isNotEmpty()) commitIndex(entries, entries, id, references)
    }

    private fun imageName(slot: Int) = "image-$slot-$historyName"

    private fun cleanImageSlots(entries: List<Entry>) {
        val used = entries.mapNotNull { it.reference?.slot }.toSet()
        imageSlotsClean = true
        for (slot in 0..REFERENCE_LIMIT) {
            if (slot !in used) {
                try {
                    delete(imageName(slot))
                } catch (_: Exception) {
                    imageSlotsClean = false
                }
            }
        }
    }

    private fun stageImages(entries: List<Entry>, id: String, images: List<EtaAttachment.Image>): List<Entry> {
        if (images.isEmpty()) return entries.map { if (it.summary.id == id) it.copy(reference = null) else it }
        val used = entries.mapNotNull { it.reference?.slot }.toSet()
        val slot = (0..REFERENCE_LIMIT).first { it !in used }
        val retained = entries.filter { it.summary.id != id && it.reference != null }.sortedBy { it.reference!!.rank }.take(REFERENCE_LIMIT - 1)
        val order = listOf(id to slot) + retained.map { it.summary.id to it.reference!!.slot }
        val ranked = order.mapIndexed { rank, (owner, position) -> owner to ImageReference(position, rank) }.toMap()
        write(imageName(slot), EtaReferenceImages.encode(id, images))
        return entries.map { it.copy(reference = ranked[it.summary.id]) }
    }

    private fun commitIndex(old: List<Entry>, desired: List<Entry>, id: String, images: List<EtaAttachment.Image>?) {
        val referencesChanged = images != null || (desired.none { it.summary.id == id } && old.any { it.summary.id == id && it.reference != null })
        var committed = old
        try {
            val next = if (images == null) desired else stageImages(desired, id, images)
            write(indexName, encodeIndex(next))
            committed = next
        } finally {
            if (referencesChanged) cleanImageSlots(committed)
        }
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
        if (entry.inFlight || entry.lastStep != null) {
            val finished = entries.map { if (it.summary.id == id) it.copy(inFlight = false, lastStep = null) else it }
            write(indexName, encodeIndex(finished))
        }
        true
    }

    fun setRunStep(id: String, expectedRevision: String?, step: EtaSavedStep?) = synchronized(lock) {
        require(validId(id))
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
        if (entry.revision != expectedRevision || !entry.inFlight) throw EtaHistoryConflict()
        val saved = step?.bounded()
        if (entry.lastStep != saved) {
            write(indexName, encodeIndex(entries.map { if (it.summary.id == id) it.copy(lastStep = saved) else it }))
        }
    }

    private fun decodeLocalChat(value: JSONObject?): EtaLocalChat? {
        if (value == null) return null
        val engine = value.optString("agent", EtaConsoleAgent.Codex.bin)
        val agent = EtaConsoleAgent.entries.firstOrNull { it.bin == engine } ?: throw IOException("Unknown local Eta agent")
        val thread = if (value.isNull("thread_id")) null else value.opt("thread_id") as? String ?: throw IOException("Invalid Eta thread ID")
        if (thread != null && !agent.validThreadId(thread)) throw IOException("Invalid Eta thread ID")
        return EtaLocalChat(thread, agent, restoreCliPermissions = !value.optBoolean("cli_approval_by_default"),
            fullArchAccess = value.optBoolean("full_arch_access"), settings = EtaConsoleSettings.decode(value.optJSONObject("options_v1")))
    }

    private fun encodeLocalChat(value: EtaLocalChat): JSONObject = JSONObject().put("agent", value.agent.bin)
        .put("thread_id", value.threadId).put("cli_approval_by_default", !value.restoreCliPermissions)
        .apply {
            if (value.fullArchAccess) put("full_arch_access", true)
            if (!value.settings.isEmpty) put("options_v1", value.settings.encode())
        }

    private fun localChatRecord(existing: JSONObject?, requested: EtaLocalChat?): JSONObject? {
        if (requested == null) return existing
        val old = decodeLocalChat(existing)
        require(old == null || old.agent == requested.agent)
        require(old?.threadId == null || requested.threadId == null || old.threadId == requested.threadId)
        return encodeLocalChat((old ?: requested).copy(threadId = old?.threadId ?: requested.threadId))
    }

    fun setLocalAccess(id: String, expected: String?, enabled: Boolean): EtaLocalChat = synchronized(lock) {
        require(validId(id))
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
        if (entry.revision != expected) throw EtaHistoryConflict()
        val local = decodeLocalChat(entry.localCodex) ?: throw EtaHistoryConflict()
        val updated = local.copy(fullArchAccess = enabled,
            restoreCliPermissions = local.restoreCliPermissions || local.fullArchAccess || enabled)
        if (updated != local) {
            write(indexName, encodeIndex(entries.map { if (it.summary.id == id) it.copy(localCodex = encodeLocalChat(updated)) else it }))
        }
        updated
    }

    fun setLocalOptions(id: String, expected: String?, options: EtaConsoleSettings): EtaLocalChat = synchronized(lock) {
        require(validId(id))
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
        if (entry.revision != expected) throw EtaHistoryConflict()
        val local = decodeLocalChat(entry.localCodex) ?: throw EtaHistoryConflict()
        val updated = local.copy(settings = options)
        if (updated != local) {
            write(indexName, encodeIndex(entries.map { if (it.summary.id == id) it.copy(localCodex = encodeLocalChat(updated)) else it }))
        }
        updated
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
        initialWorkspace: String? = null, references: List<EtaAttachment.Image>? = null,
        localCodex: EtaLocalChat? = null, sentImages: List<EtaAttachment.Image> = emptyList(),
        discardImageSet: String? = null): EtaHistoryCommit = synchronized(lock) {
        require(validId(id) && (messages.isNotEmpty() || references.isNullOrEmpty()))
        require(initialWorkspace == null || EtaWorkspace.valid(initialWorkspace))
        val entries = index()
        val old = entries.firstOrNull { it.summary.id == id }
        if (old?.revision != expected) throw EtaHistoryConflict()
        val remaining = entries.filter { it.summary.id != id }
        val fresh = if (messages.isEmpty()) null else {
            if (remaining.size >= CONVERSATION_LIMIT) throw EtaHistoryFull()
            Entry(summary(id, messages, old?.summary?.pinned == true), UUID.randomUUID().toString(), inFlight,
                if (old == null) initialWorkspace else old.workspace, old?.reference,
                localChatRecord(old?.localCodex, localCodex), old?.lastStep)
        }
        val next = listOfNotNull(fresh) + remaining
        val removedImages = if (fresh == null && old != null) {
            read(bodyName(old), BODY_LIMIT)?.let { decodeBody(it).mapNotNull(EtaMessage::imageSetId) }.orEmpty()
        } else listOfNotNull(discardImageSet)
        require(removedImages.all { setId -> uuid.matches(setId) && messages.none { it.imageSetId == setId } })
        val body = fresh?.let {
            JSONArray(messages.map { message ->
                JSONObject().put("role", message.role).put("text", message.text)
                    .put("message", message.providerMessage).put("provider", message.providerOrigin?.name)
                    .also { row ->
                        if (message.role == "user" && message.attachmentNames.isNotEmpty()) {
                            row.put("attachment_names", JSONArray(attachmentNames(message.attachmentNames)))
                        }
                        if (message.role == "user" && message.imageAttachmentNames.isNotEmpty()) {
                            row.put("image_attachment_names", JSONArray(attachmentNames(message.imageAttachmentNames)))
                            row.putOpt("image_set", message.imageSetId?.also { require(uuid.matches(it)) })
                        }
                        if (message.role == "user" && message.recoveryContinuation) row.put("recovery_continuation", true)
                        if (message.role == "user" && message.liveClarification) row.put("live_clarification", true)
                    }
            }).toString().also { ensureFits(it, BODY_LIMIT) }
        }
        val sent = if (sentImages.isEmpty()) null else {
            val message = messages.last()
            val setId = checkNotNull(message.imageSetId)
            require(message.role == "user" && uuid.matches(setId) && message.imageAttachmentNames == sentImages.map(EtaAttachment.Image::name))
            sentImageName(id, setId)
        }
        var imageStaged = false
        try {
            if (sent != null) {
                require(read(sent, EtaReferenceImages.FILE_LIMIT) == null)
                write(sent, EtaReferenceImages.encode(id, sentImages))
                imageStaged = true
            }
            if (fresh != null && body != null) write(bodyName(fresh), body)
            commitIndex(entries, next, id, references)
        } catch (failure: Exception) {
            if (fresh != null) runCatching { delete(bodyName(fresh)) }
            if (sent != null && imageStaged) runCatching { delete(sent) }
            throw failure
        }
        if (old != null) runCatching { delete(bodyName(old)) }
        removedImages.forEach { setId -> runCatching { delete(sentImageName(id, setId)) } }
        EtaHistoryCommit(fresh?.revision, next.map { it.summary })
    }

    private fun encodeIndex(entries: List<Entry>): String {
        val records = entries.map { entry ->
            JSONObject().put("id", entry.summary.id).put("title", entry.summary.title)
                .put("preview", entry.summary.preview).put("revision", entry.revision)
                .apply { if (entry.inFlight) put("in_flight", true) }
                    .apply { if (entry.summary.pinned) put("pinned", true) }
                .put("arch_workspace", entry.workspace)
                .put("local_codex", entry.localCodex)
                .put("last_step", entry.lastStep?.let { JSONObject().put("label", it.label).put("completed", it.completed) })
                .put("image_reference", entry.reference?.let { JSONObject().put("slot", it.slot).put("rank", it.rank) })
        }
        return JSONArray(records).toString().also { ensureFits(it, INDEX_LIMIT) }
    }

    private fun ensureFits(text: String, limit: Int) {
        if (text.length > limit - ENCRYPTION_OVERHEAD || text.encodeToByteArray().size > limit - ENCRYPTION_OVERHEAD) {
            throw EtaHistoryFull()
        }
    }
}
