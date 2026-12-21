package dev.omalauncher.eta

import java.io.IOException
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal class EtaHistoryConflict : IOException("The conversation changed")
internal class EtaHistoryFull(val draftLimit: Boolean = false) : IOException("The conversation storage limit was reached")

private val etaConversationUuid = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
internal fun etaConversationIdValid(id: String) = id == "legacy" || etaConversationUuid.matches(id)

internal fun EtaMessage.canEditPrompt() = role == "user" && text.isNotBlank() && text.etaPromptFits()

private val customProfileKey = Regex("CUSTOM:[0-9a-f]{64}")
private fun String?.archivedProfileKey(provider: EtaProviderId?) =
    this?.takeIf {
        provider != null && (it.startsWith("${provider.name}#") && it.etaRecipient() != null ||
            provider == EtaProviderId.CUSTOM && customProfileKey.matches(it))
    }

internal fun etaProfileKeyValid(key: String) = key.length in 1..256 &&
    key.none { it.isWhitespace() || it.isISOControl() } && Charsets.UTF_8.newEncoder().canEncode(key)

internal data class EtaLocalChat(
    val threadId: String? = null,
    val agent: EtaConsoleAgent = EtaConsoleAgent.Codex,
    val restoreCliPermissions: Boolean = false,
    val fullArchAccess: Boolean = false,
    val settings: EtaConsoleSettings = EtaConsoleSettings(),
    val savedPolicy: EtaAccessMode? = null,
) {
    init { require(threadId == null || agent.validThreadId(threadId)) }
}

internal fun decodeEtaLocalChat(value: JSONObject?): EtaLocalChat? {
    if (value == null) return null
    val engine = value.optString("agent", EtaConsoleAgent.Codex.bin)
    val agent = EtaConsoleAgent.entries.firstOrNull { it.bin == engine } ?: throw IOException("Unknown local Eta agent")
    val thread = if (value.isNull("thread_id")) null else value.opt("thread_id") as? String ?: throw IOException("Invalid Eta thread ID")
    if (thread != null && !agent.validThreadId(thread)) throw IOException("Invalid Eta thread ID")
    val access = value.optJSONObject("access_v1")
    val policy = access?.let { row ->
        if (row.opt("agent") != agent.bin) throw IOException("Mismatched Eta agent")
        EtaAccessMode.entries.firstOrNull { it.name == row.opt("mode") } ?: throw IOException("Invalid Eta access policy")
    }
    if (value.has("access_v1") && (policy == null || value.optBoolean("full_arch_access"))) throw IOException("Invalid Eta access")
    return EtaLocalChat(thread, agent, restoreCliPermissions = policy != null || !value.optBoolean("cli_approval_by_default"),
        fullArchAccess = value.optBoolean("full_arch_access"), settings = EtaConsoleSettings.decode(value.optJSONObject("options_v1")),
        savedPolicy = policy?.takeUnless {
            it.android && (value.opt("agent") != agent.bin || access.opt("scope") != EtaAccessScope.Always.name)
        })
}

internal fun encodeEtaLocalChat(value: EtaLocalChat): JSONObject = JSONObject().put("agent", value.agent.bin)
    .put("thread_id", value.threadId).put("cli_approval_by_default", !value.restoreCliPermissions && value.savedPolicy != EtaAccessMode.Android)
    .apply {
        if (value.fullArchAccess) put("full_arch_access", true)
        value.savedPolicy?.let { policy ->
            val access = JSONObject().put("agent", value.agent.bin).put("mode", policy.name)
            if (policy.android) access.put("scope", EtaAccessScope.Always.name)
            put("access_v1", access)
        }
        if (!value.settings.isEmpty) put("options_v1", value.settings.encode())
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
    val profileKey: String? = null,
    val codexNetworkInterrupted: Boolean = false,
    val retry: EtaDeferredRetry? = null,
    val partialReply: String? = null,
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
        val workspace: String? = null, val reference: ImageReference? = null, val localCodex: JSONObject? = null,
        val lastStep: EtaSavedStep? = null, val profileKey: String? = null, val codexNetworkInterrupted: Boolean = false,
        val retry: EtaDeferredRetry? = null)

    private var imageSlotsClean = false
    private val indexName = "index-$historyName"

    private companion object {
        val lock = Any()
        const val ORIGINAL = "original"
        const val BODY_LIMIT = 8 * 1024 * 1024
        const val INDEX_LIMIT = 1024 * 1024
        const val ENCRYPTION_OVERHEAD = 28
        const val CONVERSATION_LIMIT = 512
        const val MAX_ARCHIVED_ATTACHMENTS = 3
        const val REFERENCE_LIMIT = 6
    }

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
            if (role == "activity") return@List EtaMessage(role, "", journal = decodeEtaRunJournal(row.optJSONArray("journal")))
            val names = if (role == "user") row.optJSONArray("attachment_names")?.let { array ->
                attachmentNames(List(minOf(array.length(), MAX_ARCHIVED_ATTACHMENTS)) { index -> array.optString(index) })
            }.orEmpty() else emptyList()
            val images = if (role == "user") row.optJSONArray("image_attachment_names")?.let { array ->
                attachmentNames(List(minOf(array.length(), MAX_ARCHIVED_ATTACHMENTS)) { index -> array.optString(index) })
            }.orEmpty().filter { it in names } else emptyList()
            EtaMessage(role, row.getString("text"), row.optString("message").ifBlank { null }, provider, names, images,
                role == "user" && row.optBoolean("recovery_continuation"), role == "user" && row.optBoolean("live_clarification"),
                row.optString("image_set").takeIf { images.isNotEmpty() && etaConversationUuid.matches(it) },
                requestId = row.optString("request_id").takeIf { role == "user" && etaConversationUuid.matches(it) },
                artifactTurnId = row.optString("artifact_turn").takeIf { role == "user" && etaConversationUuid.matches(it) },
                turnPlan = decodeEtaTurnPlan(row.optJSONObject("turn_plan")).takeIf { role == "user" },
                quote = decodeEtaQuote(row.optJSONObject("quote")).takeIf { role == "user" },
                planRevision = role == "user" && row.optBoolean("live_clarification") && row.optBoolean("plan_revision"),
                providerProfileKey = row.optString("provider_profile").archivedProfileKey(provider))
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
        return parseIndex(text)
    }

    private fun parseIndex(text: String): List<Entry> {
        val rows = JSONArray(text)
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val id = row.getString("id")
            val revision = row.optString("revision", ORIGINAL)
            require(etaConversationIdValid(id) && (revision == ORIGINAL || etaConversationUuid.matches(revision)))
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
            val profileKey = if (row.isNull("profile_key")) null else {
                (row.opt("profile_key") as? String)?.takeIf(::etaProfileKeyValid) ?: throw IOException("Invalid Eta profile key")
            }
            Entry(EtaConversationSummary(id, row.getString("title"), row.getString("preview"), row.optBoolean("pinned"),
                row.optBoolean("renamed")), revision,
                row.optBoolean("in_flight", false), workspace, reference, row.optJSONObject("local_codex"), lastStep, profileKey,
                row.opt("codex_network_interrupted") == true, EtaDeferredRetry.read(row.optJSONObject("api_retry")))
        }
    }

    private fun Entry.portable(): Entry {
        val console = decodeEtaLocalChat(localCodex)?.let {
            encodeEtaLocalChat(EtaLocalChat(agent = it.agent, settings = it.settings))
        }
        return copy(localCodex = console, inFlight = false, codexNetworkInterrupted = false, retry = null,
            reference = null, lastStep = null)
    }

    fun exportChats(modified: (String) -> Long, emit: (String, Long, ByteArray) -> Unit) {
        val entries = synchronized(lock) { readIndex() }
        for (entry in entries) {
            val name = bodyName(entry)
            val text = synchronized(lock) { read(name, BODY_LIMIT) } ?: throw EtaHistoryConflict()
            val header = encodeIndex(listOf(entry.portable()))
            emit("$historyName/${entry.summary.id}", modified(name), "$header\n$text".toByteArray())
        }
    }

    inner class ImportChats {
        private val original = synchronized(lock) { readIndex() }
        private val entries = original.associateByTo(linkedMapOf()) { it.summary.id }

        fun add(id: String, data: ByteArray): String? {
            require(etaConversationIdValid(id))
            if (id in entries) return null
            if (entries.size >= CONVERSATION_LIMIT) throw EtaHistoryFull()
            val text = data.decodeToString(throwOnInvalidSequence = true)
            val header = text.substringBefore('\n')
            ensureFits(header, INDEX_LIMIT)
            val entry = parseIndex(header).single().portable().copy(revision = UUID.randomUUID().toString())
            require(entry.summary.id == id)
            val body = text.substringAfter('\n', "")
            ensureFits(body, BODY_LIMIT)
            require(decodeBody(body).isNotEmpty())
            entries[id] = entry
            return bodyName(entry).also { write(it, body) }
        }

        fun finish() {
            if (entries.size != original.size) write(indexName, encodeIndex(entries.values.toList()))
        }
    }

    fun conversations(): List<EtaConversationSummary> = synchronized(lock) { index().map { it.summary } }

    private val dates = mutableMapOf<String, Long>()

    fun datedConversations(modified: (String) -> Long): List<EtaConversationSummary> {
        val entries = synchronized(lock) { index() }
        return synchronized(dates) {
            val names = entries.map(::bodyName)
            dates.keys.retainAll(names.toSet())
            entries.mapIndexed { i, entry ->
                val name = names[i]
                val updated = dates[name] ?: modified(name).also { if (it > 0) dates[name] = it }
                entry.summary.copy(updatedAt = updated)
            }
        }
    }

    fun searchConversations(checkActive: () -> Unit): Sequence<EtaHistorySearchConversation> = sequence {
        checkActive()
        val entries = etaTryReadHistory { synchronized(lock) { readIndex() } } ?: return@sequence
        for (entry in entries.take(CONVERSATION_LIMIT)) {
            checkActive()
            val row = etaTryReadHistory { searchEntry(entry) } ?: continue
            yield(row)
        }
    }

    fun searchConversation(id: String): EtaHistorySearchConversation? = synchronized(lock) {
        require(etaConversationIdValid(id))
        readIndex().firstOrNull { it.summary.id == id }?.let(::searchEntry)
    }

    private fun searchEntry(entry: Entry): EtaHistorySearchConversation? {
        val body = synchronized(lock) { read(bodyName(entry), BODY_LIMIT) } ?: return null
        return EtaHistorySearchConversation(entry.summary, entry.revision, etaDisplayHistory(decodeBody(body)))
    }

    fun setPinned(id: String, pinned: Boolean) = updateSummary(id) { it.copy(pinned = pinned) }

    fun rename(id: String, title: String) = updateSummary(id) {
        val safe = etaHistoryNameInput(title)
        require(safe.isNotEmpty())
        it.copy(title = safe, renamed = true)
    }

    private fun updateSummary(id: String, update: (EtaConversationSummary) -> EtaConversationSummary): List<EtaConversationSummary> = synchronized(lock) {
        require(etaConversationIdValid(id))
        val entries = index()
        val next = entries.map { entry ->
            if (entry.summary.id == id) entry.copy(summary = update(entry.summary)) else entry
        }
        if (next != entries) write(indexName, encodeIndex(next))
        next.map { it.summary }
    }

    fun branchConversation(
        id: String, destination: String, revision: String, index: Int, profile: String?, agent: EtaConsoleAgent?,
        reviewed: EtaMessage? = null, title: String? = null, editDrafts: EtaDraftStorage? = null,
    ): EtaHistoryCommit = synchronized(lock) {
        val original = history(id)
        if (original.revision != revision || original.inFlight || original.localCodex?.agent != agent) throw EtaHistoryConflict()
        if (agent == null) {
            val recipient = profile.etaRecipient() ?: throw EtaHistoryConflict()
            if (original.profileKey.etaRecipient() != recipient || !original.messages.maySendHistoryTo(profile)) throw EtaHistoryConflict()
        } else if (original.profileKey != profile) throw EtaHistoryConflict()
        val visible = etaDisplayHistory(original.messages)
        val selected = visible.getOrNull(index) ?: throw EtaHistoryConflict()
        if (selected.role !in setOf("assistant", "user") || reviewed != null && selected != reviewed) throw EtaHistoryConflict()
        val editing = editDrafts != null
        if (editing && (reviewed == null || !selected.canEditPrompt())) throw EtaHistoryConflict()
        val prefix = visible.take(if (editing) index else index + 1).mapNotNull { row ->
            if (row.role !in setOf("assistant", "user")) return@mapNotNull null
            val text = row.text.ifBlank { row.attachmentNames.joinToString() }
            text.takeIf(String::isNotBlank)?.let { EtaMessage(row.role, it) }
        }
        if (prefix.firstOrNull()?.role != "user" && !(editing && prefix.isEmpty())) throw EtaHistoryConflict()
        val local = original.localCodex?.let { EtaLocalChat(agent = it.agent, settings = it.settings) }
        fun commit(): EtaHistoryCommit {
            if (prefix.isEmpty()) return EtaHistoryCommit(null, conversations())
            val history = if (local == null) prefix else {
                val brief = etaPrepareChatBrief(prefix, EtaBriefLabels("Goal", "Summary", "Recent answers", "Attachments"))
                etaApplyContextBrief(prefix, brief)
            }
            return save(destination, null, history, initialWorkspace = original.workspace, profileKey = profile, localCodex = local,
                initialTitle = title)
        }
        if (editDrafts == null) return@synchronized commit()
        checkRevision(destination, null)
        val draft = EtaDraft(selected.text, profileKey = profile, localChat = local, workspace = original.workspace)
        editDrafts.createBranch(historyName, destination, draft, ::commit)
    }

    private fun partialName(id: String) = "partial-$id-$historyName"

    private fun Entry.acceptsPartial(expected: String, owner: String) =
        inFlight && localCodex == null && retry == null && revision == expected &&
            owner.etaRecipient() != null && profileKey == owner

    fun savePartial(id: String, expected: String, owner: String, text: String): Boolean = synchronized(lock) {
        require(etaConversationIdValid(id))
        val current = readIndex().firstOrNull { it.summary.id == id } ?: return@synchronized false
        if (!current.acceptsPartial(expected, owner) || text.isBlank()) return@synchronized false
        val data = JSONObject().put("revision", expected).put("profile", owner)
            .put("text", text.etaTextPrefix(ETA_REPLY_LIMIT))
        write(partialName(id), data.toString())
        true
    }

    fun clearPartial(id: String, expected: String, owner: String) = synchronized(lock) {
        require(etaConversationIdValid(id))
        val current = readIndex().firstOrNull { it.summary.id == id } ?: return@synchronized
        if (current.acceptsPartial(expected, owner)) delete(partialName(id))
    }

    private fun partial(entry: Entry): String? {
        val owner = entry.profileKey ?: return null
        if (!entry.acceptsPartial(entry.revision, owner)) return null
        return try {
            val data = JSONObject(read(partialName(entry.summary.id), ETA_REPLY_LIMIT * 6 + 2048) ?: return null)
            if (data.opt("revision") != entry.revision || data.opt("profile") != owner) return null
            (data.opt("text") as? String)?.takeIf { it.isNotBlank() && it.length <= ETA_REPLY_LIMIT }
        } catch (_: Exception) {
            null
        }
    }

    private fun discardPartial(entry: Entry) {
        if (entry.inFlight && entry.localCodex == null) runCatching { delete(partialName(entry.summary.id)) }.getOrNull()
    }

    fun history(id: String): EtaHistorySnapshot = synchronized(lock) {
        require(etaConversationIdValid(id))
        val entry = index().firstOrNull { it.summary.id == id } ?: return@synchronized EtaHistorySnapshot()
        val body = read(bodyName(entry), BODY_LIMIT) ?: throw IOException("Missing Eta conversation")
        val chat = decodeEtaLocalChat(entry.localCodex)
        EtaHistorySnapshot(entry.revision, decodeBody(body), entry.inFlight, entry.workspace, chat, entry.lastStep, entry.profileKey,
            entry.inFlight && chat?.agent == EtaConsoleAgent.Codex && chat.threadId != null && entry.codexNetworkInterrupted,
            entry.retry.takeIf { entry.inFlight && chat == null }, partial(entry))
    }

    fun reference(id: String): List<EtaAttachment.Image> = synchronized(lock) {
        require(etaConversationIdValid(id))
        val ref = index().firstOrNull { it.summary.id == id }?.reference ?: return@synchronized emptyList()
        val contents = read(imageName(ref.slot), EtaReferenceImages.FILE_LIMIT) ?: return@synchronized emptyList()
        EtaReferenceImages.decode(id, contents)
    }

    fun sentImages(id: String, setId: String): List<EtaAttachment.Image> = synchronized(lock) {
        require(etaConversationIdValid(id) && etaConversationUuid.matches(setId))
        val contents = read(sentImageName(id, setId), EtaReferenceImages.FILE_LIMIT) ?: return@synchronized emptyList()
        EtaReferenceImages.decode(id, contents)
    }

    private fun sentImageName(id: String, setId: String) = "sent-$id-$setId-$historyName"

    fun replaceReference(id: String, expectedRevision: String?, references: List<EtaAttachment.Image>) = synchronized(lock) {
        require(etaConversationIdValid(id))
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
        require(etaConversationIdValid(id))
        if (index().firstOrNull { it.summary.id == id }?.revision != expected) throw EtaHistoryConflict()
    }

    fun finishRun(id: String, expected: String?): Boolean = synchronized(lock) {
        require(etaConversationIdValid(id))
        if (expected == null) return@synchronized false
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: return@synchronized false
        if (entry.revision != expected) return@synchronized false
        if (entry.inFlight || entry.lastStep != null) {
            val finished = entries.map {
                if (it.summary.id == id) it.copy(inFlight = false, lastStep = null, codexNetworkInterrupted = false, retry = null) else it
            }
            write(indexName, encodeIndex(finished))
            discardPartial(entry)
        }
        true
    }

    fun setRetry(id: String, expected: String?, token: EtaDeferredRetry) =
        updateRun(id, expected) {
            if (it.retry != null || it.localCodex != null || it.lastStep != null || it.profileKey.etaRecipient() == null ||
                EtaDeferredRetry.read(token.json()) != token) throw EtaHistoryConflict()
            it.copy(retry = token)
        }

    fun takeRetry(id: String, expected: String?, token: EtaDeferredRetry) =
        updateRun(id, expected) {
            if (it.retry != token) throw EtaHistoryConflict()
            it.copy(retry = null)
        }

    fun setRunStep(id: String, expectedRevision: String?, step: EtaSavedStep?) =
        updateRun(id, expectedRevision) { it.copy(lastStep = step?.bounded(), retry = null) }

    fun confirmCodexResume(id: String, expectedRevision: String?) =
        updateRun(id, expectedRevision) { it.copy(codexNetworkInterrupted = false) }

    fun bindLocalThread(id: String, expectedRevision: String?, agent: EtaConsoleAgent, thread: String) =
        updateRun(id, expectedRevision) { entry ->
            val chat = decodeEtaLocalChat(entry.localCodex) ?: throw EtaHistoryConflict()
            if (chat.agent != agent || chat.threadId != null && chat.threadId != thread) throw EtaHistoryConflict()
            if (chat.threadId == thread) entry else entry.copy(localCodex = encodeEtaLocalChat(chat.copy(threadId = thread)))
        }

    fun checkCodexRun(id: String, expectedRevision: String, chat: EtaLocalChat, workspace: String?) =
        updateRun(id, expectedRevision) { entry ->
            if (chat.agent != EtaConsoleAgent.Codex || chat.threadId == null ||
                entry.workspace != workspace || decodeEtaLocalChat(entry.localCodex) != chat) throw EtaHistoryConflict()
            entry
        }

    fun replaceMissingCodexThread(id: String, expectedRevision: String?, previous: EtaLocalChat, workspace: String?, thread: String) =
        updateRun(id, expectedRevision) { entry ->
            if (previous.agent != EtaConsoleAgent.Codex || previous.threadId == null || previous.threadId == thread ||
                entry.workspace != workspace || decodeEtaLocalChat(entry.localCodex) != previous) throw EtaHistoryConflict()
            entry.copy(localCodex = encodeEtaLocalChat(previous.copy(threadId = thread)))
        }

    private fun updateRun(id: String, expectedRevision: String?, update: (Entry) -> Entry) = synchronized(lock) {
        require(etaConversationIdValid(id))
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
        if (entry.revision != expectedRevision || !entry.inFlight) throw EtaHistoryConflict()
        val updated = update(entry)
        if (updated != entry) {
            write(indexName, encodeIndex(entries.map { if (it.summary.id == id) updated else it }))
        }
    }

    private fun localChatRecord(existing: JSONObject?, requested: EtaLocalChat?): JSONObject? {
        if (requested == null) return existing
        val old = decodeEtaLocalChat(existing)
        require(old == null || old.agent == requested.agent)
        require(old?.threadId == null || requested.threadId == null || old.threadId == requested.threadId)
        return encodeEtaLocalChat((old ?: requested).copy(threadId = old?.threadId ?: requested.threadId,
            restoreCliPermissions = old?.restoreCliPermissions == true || requested.restoreCliPermissions))
    }

    fun prepareInheritedRoot(id: String, expected: String?, local: EtaLocalChat): EtaLocalChat = synchronized(lock) {
        require(etaConversationIdValid(id) && local.savedAccess.mode == EtaAccessMode.Default)
        val marked = local.copy(restoreCliPermissions = true)
        if (expected != null && !local.restoreCliPermissions) {
            val entries = index()
            val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
            if (entry.revision != expected || decodeEtaLocalChat(entry.localCodex) != local) throw EtaHistoryConflict()
            val updated = entry.copy(localCodex = localChatRecord(entry.localCodex, marked))
            write(indexName, encodeIndex(entries.map { if (it.summary.id == id) updated else it }))
        }
        marked
    }

    fun setLocalAccess(id: String, expected: String?, enabled: Boolean): EtaLocalChat =
        setLocalAccess(id, expected, if (enabled) EtaAccessGrant(EtaAccessMode.Arch, EtaAccessScope.Always) else EtaAccessGrant())

    fun setLocalAccess(
        id: String, expected: String?, grant: EtaAccessGrant, expectedAgent: EtaConsoleAgent? = null,
    ): EtaLocalChat = synchronized(lock) {
        require(etaConversationIdValid(id))
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
        if (entry.revision != expected) throw EtaHistoryConflict()
        val local = decodeEtaLocalChat(entry.localCodex) ?: throw EtaHistoryConflict()
        if (expectedAgent != null && local.agent != expectedAgent) throw EtaHistoryConflict()
        val updated = grant.applyTo(local)
        if (updated != local) {
            write(indexName, encodeIndex(entries.map { if (it.summary.id == id) it.copy(localCodex = encodeEtaLocalChat(updated)) else it }))
        }
        updated
    }

    fun setLocalOptions(id: String, expected: String?, options: EtaConsoleSettings): EtaLocalChat = synchronized(lock) {
        require(etaConversationIdValid(id))
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
        if (entry.revision != expected) throw EtaHistoryConflict()
        val local = decodeEtaLocalChat(entry.localCodex) ?: throw EtaHistoryConflict()
        val updated = local.copy(settings = options)
        if (updated != local) {
            write(indexName, encodeIndex(entries.map { if (it.summary.id == id) it.copy(localCodex = encodeEtaLocalChat(updated)) else it }))
        }
        updated
    }

    fun setWorkspace(id: String, expected: String?, path: String?) = synchronized(lock) {
        require(etaConversationIdValid(id) && (path == null || EtaWorkspace.valid(path)))
        val entries = index()
        val entry = entries.firstOrNull { it.summary.id == id } ?: throw EtaHistoryConflict()
        if (entry.revision != expected) throw EtaHistoryConflict()
        if (entry.workspace != path) {
            write(indexName, encodeIndex(entries.map { if (it.summary.id == id) it.copy(workspace = path, retry = null) else it }))
        }
    }

    fun compactContext(id: String, expected: String?, brief: String): EtaHistoryCommit = synchronized(lock) {
        require(etaContextBriefValid(brief))
        val current = history(id)
        if (current.revision == null || current.revision != expected || current.inFlight) throw EtaHistoryConflict()
        val rows = etaApplyContextBrief(current.messages, brief)
        save(id, expected, rows, localCodex = current.localCodex?.copy(threadId = null), retireLocalThread = true)
    }

    fun save(id: String, expected: String?, messages: List<EtaMessage>, inFlight: Boolean = false,
        initialWorkspace: String? = null, references: List<EtaAttachment.Image>? = null,
        localCodex: EtaLocalChat? = null, sentImages: List<EtaAttachment.Image> = emptyList(),
        discardImageSet: String? = null, profileKey: String? = null, retireLocalThread: Boolean = false,
        resetStep: Boolean = false, codexNetworkInterrupted: Boolean = false,
        completedImageSet: String? = null, initialTitle: String? = null): EtaHistoryCommit = synchronized(lock) {
        require(etaConversationIdValid(id) && (messages.isNotEmpty() || references.isNullOrEmpty()))
        require(initialWorkspace == null || EtaWorkspace.valid(initialWorkspace))
        require(profileKey == null || etaProfileKeyValid(profileKey))
        require(!codexNetworkInterrupted || inFlight && messages.isNotEmpty())
        val entries = index()
        val old = entries.firstOrNull { it.summary.id == id }
        if (old?.revision != expected) throw EtaHistoryConflict()
        if (retireLocalThread) require(old != null && !old.inFlight && !inFlight && localCodex?.threadId == null &&
            messages.lastOrNull()?.role == ETA_CONTEXT_BRIEF_ROLE)
        val remaining = entries.filter { it.summary.id != id }
        val fresh = if (messages.isEmpty()) null else {
            if (remaining.size >= CONVERSATION_LIMIT) throw EtaHistoryFull()
            val automatic = summary(id, messages, old?.summary?.pinned == true)
            val title = old?.summary?.takeIf { it.renamed }?.title
                ?: initialTitle?.takeIf { old == null }?.let(::etaHistoryNameInput)?.takeIf(String::isNotBlank)
            val named = title?.let { automatic.copy(title = it, renamed = true) }
            Entry(named ?: automatic, UUID.randomUUID().toString(), inFlight,
                if (old == null) initialWorkspace else old.workspace, old?.reference,
                if (retireLocalThread) localCodex?.let(::encodeEtaLocalChat) else localChatRecord(old?.localCodex, localCodex),
                old?.lastStep.takeUnless { resetStep || retireLocalThread }, profileKey ?: old?.profileKey, codexNetworkInterrupted)
        }
        val next = listOfNotNull(fresh) + remaining
        val removedImages = if (fresh == null && old != null) {
            read(bodyName(old), BODY_LIMIT)?.let { decodeBody(it).mapNotNull(EtaMessage::imageSetId) }.orEmpty()
        } else listOfNotNull(discardImageSet)
        require(removedImages.all { setId -> etaConversationUuid.matches(setId) && messages.none { it.imageSetId == setId } })
        val body = fresh?.let {
            JSONArray(messages.map { message ->
                if (message.role == "activity") return@map JSONObject().put("role", "activity").put("text", "")
                    .put("journal", encodeEtaRunJournal(message.journal))
                JSONObject().put("role", message.role).put("text", message.text)
                    .put("message", message.providerMessage).put("provider", message.providerOrigin?.name)
                    .putOpt("provider_profile", message.providerProfileKey.archivedProfileKey(message.providerOrigin))
                    .also { row ->
                        if (message.role == "user" && message.attachmentNames.isNotEmpty()) {
                            row.put("attachment_names", JSONArray(attachmentNames(message.attachmentNames)))
                        }
                        if (message.role == "user" && message.imageAttachmentNames.isNotEmpty()) {
                            row.put("image_attachment_names", JSONArray(attachmentNames(message.imageAttachmentNames)))
                            row.putOpt("image_set", message.imageSetId?.also { require(etaConversationUuid.matches(it)) })
                        }
                        if (message.role == "user") row.putOpt("request_id", message.requestId?.also { require(etaConversationUuid.matches(it)) })
                        if (message.role == "user") row.putOpt("artifact_turn", message.artifactTurnId?.also { require(etaConversationUuid.matches(it)) })
                        if (message.role == "user") row.putOpt("turn_plan", message.turnPlan?.archiveJson())
                        if (message.role == "user") row.putOpt("quote", message.quote?.encode())
                        if (message.role == "user" && message.recoveryContinuation) row.put("recovery_continuation", true)
                        if (message.role == "user" && message.liveClarification) {
                            row.put("live_clarification", true)
                            if (message.planRevision) row.put("plan_revision", true)
                        }
                    }
            }).toString().also { ensureFits(it, BODY_LIMIT) }
        }
        require(completedImageSet == null || !inFlight && sentImages.isNotEmpty() &&
            messages.lastOrNull()?.role == "assistant" && messages.getOrNull(messages.lastIndex - 1)?.imageSetId == completedImageSet &&
            messages.count { it.imageSetId == completedImageSet } == 1)
        val sent = if (sentImages.isEmpty()) null else {
            val message = if (completedImageSet == null) messages.last() else messages[messages.lastIndex - 1]
            val setId = checkNotNull(message.imageSetId)
            require(message.role == "user" && etaConversationUuid.matches(setId) && message.imageAttachmentNames == sentImages.map(EtaAttachment.Image::name))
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
        if (old != null) {
            runCatching { delete(bodyName(old)) }
            discardPartial(old)
        }
        removedImages.forEach { setId -> runCatching { delete(sentImageName(id, setId)) } }
        EtaHistoryCommit(fresh?.revision, next.map { it.summary })
    }

    private fun encodeIndex(entries: List<Entry>): String {
        val records = entries.map { entry ->
            JSONObject().put("id", entry.summary.id).put("title", entry.summary.title)
                .put("preview", entry.summary.preview).put("revision", entry.revision)
                .apply { if (entry.inFlight) put("in_flight", true) }
                .apply { if (entry.codexNetworkInterrupted) put("codex_network_interrupted", true) }
                .apply { if (entry.summary.pinned) put("pinned", true) }
                .apply { if (entry.summary.renamed) put("renamed", true) }
                .put("arch_workspace", entry.workspace)
                .put("local_codex", entry.localCodex)
                .put("api_retry", entry.retry?.json())
                .put("profile_key", entry.profileKey)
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
