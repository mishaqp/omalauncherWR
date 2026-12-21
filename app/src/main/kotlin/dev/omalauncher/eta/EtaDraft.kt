package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class EtaDraft(
    val text: String = "",
    val attachments: List<EtaAttachment> = emptyList(),
    val profileKey: String? = null,
    val localChat: EtaLocalChat? = null,
    val workspace: String? = null,
    val referenceOverride: Boolean? = null,
    val queued: EtaQueuedMessage? = null,
    val quote: EtaQuote? = null,
    val following: List<EtaQueuedMessage> = emptyList(),
) {
    val messageQueue get() = listOfNotNull(queued) + following
}

internal class EtaChatContextPolicy(id: String?, localChat: EtaLocalChat?, queued: EtaQueuedMessage?, quote: EtaQuote? = null) {
    val changeFocus = queued == null
    val changeWorkspace = changeFocus && localChat?.threadId == null
    val replaceAgent = changeFocus && id == null && quote == null
}

internal enum class EtaQueueDelivery(val wire: String) {
    AfterRun("after_run"), OnReconnect("on_reconnect"), Manual("manual"), VerifyDelivery("verify_delivery"),
}

internal data class EtaQueuedMessage(
    val id: String, val text: String, val attachments: List<EtaAttachment>, val quote: EtaQuote? = null,
    val delivery: EtaQueueDelivery = EtaQueueDelivery.AfterRun,
) {
    init {
        require(id != "legacy" && etaConversationIdValid(id))
        require(text.isNotBlank() || attachments.isNotEmpty())
    }

    fun stillPending(history: List<EtaMessage>): Boolean = delivery != EtaQueueDelivery.VerifyDelivery &&
        (delivery == EtaQueueDelivery.OnReconnect || delivery == EtaQueueDelivery.Manual || history.any { it.role == "user" }) &&
        history.none { it.role == "user" && it.requestId == id }

    fun shouldFollowRun(queueIdAtStart: String?, outcome: EtaRunOutcome, visible: Boolean): Boolean =
        delivery == EtaQueueDelivery.AfterRun && visible && outcome == EtaRunOutcome.Completed && id != queueIdAtStart

    fun shouldSendOnReconnect(history: List<EtaMessage>, network: EtaNetworkStatus, visible: Boolean, canStart: Boolean): Boolean =
        delivery == EtaQueueDelivery.OnReconnect && visible && canStart && network == EtaNetworkStatus.Available && stillPending(history)

    fun asDraft() = EtaDraft(text, attachments, referenceOverride = false, quote = quote)
}

internal fun EtaQueuedMessage.followsQueuedTurn(
    headAtStart: String?, sentId: String?, outcome: EtaRunOutcome, visible: Boolean,
): Boolean = headAtStart == sentId && shouldFollowRun(headAtStart, outcome, visible)

internal fun List<EtaQueuedMessage>.afterQueuedRun(dispatching: String?, outcome: EtaRunOutcome): List<EtaQueuedMessage> {
    val head = firstOrNull() ?: return this
    if (outcome != EtaRunOutcome.Stopped || head.id != dispatching || head.delivery != EtaQueueDelivery.OnReconnect) return this
    return listOf(head.copy(delivery = EtaQueueDelivery.Manual)) + drop(1)
}

internal fun EtaDraft.afterQueuedRun(dispatching: String?, outcome: EtaRunOutcome): EtaDraft {
    val queue = messageQueue
    val remaining = queue.afterQueuedRun(dispatching, outcome)
    return if (queue === remaining) this else copy(queued = remaining.first())
}

internal fun List<EtaQueuedMessage>.withoutFollowup(
    item: EtaQueuedMessage, history: List<EtaMessage>,
): List<EtaQueuedMessage> {
    val remaining = this - item
    if (item != firstOrNull() || remaining.isEmpty() || history.any { it.role == "user" } ||
        item.delivery != EtaQueueDelivery.OnReconnect && item.delivery != EtaQueueDelivery.Manual) return remaining
    return listOf(remaining.first().copy(delivery = EtaQueueDelivery.Manual)) + remaining.drop(1)
}

internal fun List<EtaQueuedMessage>.moveFollowup(
    item: EtaQueuedMessage, delta: Int, dispatching: String?, history: List<EtaMessage>,
): List<EtaQueuedMessage> {
    val from = indexOf(item)
    val to = from + delta
    if (delta != -1 && delta != 1 || from !in indices || to !in indices) return this
    val offlineTail = from > 0 && to > 0 && history.none { it.role == "user" } &&
        (first().delivery == EtaQueueDelivery.OnReconnect || first().delivery == EtaQueueDelivery.Manual)
    fun EtaQueuedMessage.movable() = id != dispatching && delivery == EtaQueueDelivery.AfterRun && (offlineTail || stillPending(history))
    if (!item.movable() || !this[to].movable()) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

internal const val ETA_FOLLOWUP_LIMIT = 16
internal const val ETA_DRAFT_EDIT_SOURCE_LIMIT = 2 * 1024 * 1024
internal const val ETA_DRAFT_LIMIT = 16
private const val DRAFT_VERSION = 1
private const val SINGLE_QUEUE_VERSION = 3
private const val DRAFT_METADATA_VERSION = 4
private const val DRAFT_QUEUE_LIMIT = 2 * 1024 * 1024
private const val DRAFT_BODY_LIMIT = 7 * 1024 * 1024 + DRAFT_QUEUE_LIMIT
private const val DRAFT_INDEX_LIMIT = 64 * 1024
private const val DRAFT_METADATA_LIMIT = 48 * 1024 + 6 * ETA_PROMPT_LIMIT
private const val DRAFT_ATTACHMENT_TEXT_LIMIT = 64 * 1024
private const val DRAFT_JPEG_LIMIT = 350 * 1024
private const val GCM_OVERHEAD = 28

internal class EtaDraftStorage(
    private val scope: String,
    private val lock: Any,
    private val read: (String, Int) -> ByteArray?,
    private val write: (String, ByteArray) -> Unit,
    private val delete: (String) -> Unit,
    private val names: () -> List<String>,
) {
    private data class Entry(val scope: String, val id: String, val generation: String, val preview: String) {
        val filename get() = "body-$generation-$id-$scope"
    }

    init { require(scopePattern.matches(scope)) }

    private var cleaned = false

    private fun index(): List<Entry> {
        val contents = read(INDEX, DRAFT_INDEX_LIMIT) ?: return emptyList()
        val rows = Versioned.read(contents.decodeToString(throwOnInvalidSequence = true), DRAFT_VERSION) as? JSONArray
            ?: throw IOException("Invalid Eta draft index")
        require(rows.length() <= ETA_DRAFT_LIMIT)
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val scope = row.getString("scope")
            val id = row.getString("id")
            val generation = row.getString("generation")
            require(scopePattern.matches(scope) && etaConversationIdValid(id) && generation != "legacy" && etaConversationIdValid(generation))
            Entry(scope, id, generation, row.getString("preview").etaTextPrefix(140))
        }.also { entries -> require(entries.distinctBy { it.scope to it.id }.size == entries.size) }
    }

    private fun saveIndex(entries: List<Entry>) {
        val rows = JSONArray(entries.map { row ->
            JSONObject().put("scope", row.scope).put("id", row.id).put("generation", row.generation).put("preview", row.preview)
        })
        val contents = Versioned.write(DRAFT_VERSION, rows).encodeToByteArray()
        if (contents.size > DRAFT_INDEX_LIMIT - GCM_OVERHEAD) throw EtaHistoryFull()
        write(INDEX, contents)
    }

    private fun cleanUnused(entries: List<Entry>) {
        val retained = entries.map(Entry::filename).toSet()
        cleaned = true
        for (name in names().map { it.removeSuffix(".new").removeSuffix(".bak") }.distinct()) {
            if (bodyPattern.matches(name) && name !in retained && runCatching { delete(name) }.isFailure) cleaned = false
        }
    }

    fun load(id: String): EtaDraft? = synchronized(lock) {
        require(etaConversationIdValid(id))
        val entry = index().firstOrNull { it.scope == scope && it.id == id } ?: return@synchronized null
        val contents = read(entry.filename, DRAFT_BODY_LIMIT) ?: throw IOException("Missing Eta draft")
        decodeEtaDraft(contents)
    }

    fun conversations(): List<EtaConversationSummary> = synchronized(lock) {
        index().filter { it.scope == scope }.map { EtaConversationSummary(it.id, "", it.preview) }
    }

    fun createBranch(history: String, id: String, draft: EtaDraft, commit: () -> EtaHistoryCommit): EtaHistoryCommit =
        synchronized(lock) {
            if (scope != history || id == "legacy" || index().any { it.scope == scope && it.id == id }) throw EtaHistoryConflict()
            save(id, draft)
            try {
                commit()
            } catch (failure: Exception) {
                runCatching { save(id, null) }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }

    fun save(id: String, draft: EtaDraft?): Unit = synchronized(lock) {
        require(etaConversationIdValid(id))
        val entries = index()
        if (!cleaned) cleanUnused(entries)
        val old = entries.firstOrNull { it.scope == scope && it.id == id }
        if (draft == null) {
            if (old != null) {
                saveIndex(entries - old)
                if (runCatching { delete(old.filename) }.isFailure) cleaned = false
            }
            return@synchronized
        }
        if (old == null && entries.size >= ETA_DRAFT_LIMIT) throw EtaHistoryFull(draftLimit = true)
        val contents = encodeEtaDraft(draft)
        val preview = draft.text.trim().ifBlank { draft.attachments.joinToString(", ") { it.name } }.ifBlank {
            draft.queued?.let { it.text.trim().ifBlank { it.attachments.joinToString(", ") { file -> file.name } } }.orEmpty()
        }.etaTextPrefix(140)
        val fresh = Entry(scope, id, UUID.randomUUID().toString(), preview)
        try {
            write(fresh.filename, contents)
            saveIndex(listOf(fresh) + entries.filterNot { it == old })
        } catch (failure: Exception) {
            if (runCatching { delete(fresh.filename) }.isFailure) cleaned = false
            throw failure
        }
        if (old != null && runCatching { delete(old.filename) }.isFailure) cleaned = false
    }

    private companion object {
        const val INDEX = "drafts-index.bin"
        val scopePattern = Regex("history(?:-[0-9a-f]{64})?\\.bin")
        val bodyPattern = Regex("body-[0-9a-f-]{36}-(?:legacy|[0-9a-f-]{36})-${scopePattern.pattern}")
    }
}

private fun validateEtaDraft(value: EtaDraft) {
    require(value.text.etaPromptFits() && Charsets.UTF_8.newEncoder().canEncode(value.text))
    require(value.queued != null || value.following.isEmpty())
    require(value.following.size < ETA_FOLLOWUP_LIMIT)
    require(value.following.all { it.delivery == EtaQueueDelivery.AfterRun })
    require(value.messageQueue.distinctBy { it.id }.size == value.messageQueue.size)
    require(value.profileKey == null || etaProfileKeyValid(value.profileKey))
    require(value.workspace == null || EtaWorkspace.valid(value.workspace))
    value.localChat?.settings?.let { require(it == EtaConsoleSettings.decode(it.encode())) }
    require(value.attachments.size <= ETA_ATTACHMENT_COUNT && value.attachments.count { it is EtaAttachment.Image } <= ETA_ATTACHMENT_IMAGE_COUNT)
    var textBytes = 0
    for (attachment in value.attachments) {
        val name = attachment.name
        require(name.length in 1..96 && name.isNotBlank() && name == name.trim() && '/' !in name && '\\' !in name &&
            name.codePoints().noneMatch { Character.isISOControl(it) || Character.getType(it) == Character.FORMAT.toInt() } &&
            Charsets.UTF_8.newEncoder().canEncode(name))
        when (attachment) {
            is EtaAttachment.Image -> {
                val jpeg = attachment.jpeg
                require(jpeg.size in 4..DRAFT_JPEG_LIMIT && jpeg[0] == 0xff.toByte() && jpeg[1] == 0xd8.toByte() &&
                    jpeg[jpeg.lastIndex - 1] == 0xff.toByte() && jpeg.last() == 0xd9.toByte())
            }
            is EtaAttachment.Text -> {
                require(attachment.content.length <= DRAFT_ATTACHMENT_TEXT_LIMIT)
                val length = attachment.content.encodeToByteArray(throwOnInvalidSequence = true).size
                require(length <= DRAFT_ATTACHMENT_TEXT_LIMIT)
                textBytes += length
            }
        }
    }
    require(textBytes <= ETA_ATTACHMENT_TEXT_BYTES)
}

private fun encodeEtaDraft(value: EtaDraft): ByteArray {
    validateEtaDraft(value)
    val version = when {
        value.queued == null -> DRAFT_VERSION
        value.following.isEmpty() && value.queued.delivery != EtaQueueDelivery.Manual -> SINGLE_QUEUE_VERSION
        else -> DRAFT_METADATA_VERSION
    }
    val metadata = Versioned.write(version,
        JSONObject().put("text", value.text).put("profile_key", value.profileKey)
        .put("local_chat", value.localChat?.let(::encodeEtaLocalChat)).put("workspace", value.workspace)
        .put("reference_override", value.referenceOverride).put("queued_id", value.queued?.id).put("quote", value.quote?.encode())
        .put("queued_delivery", value.queued?.delivery?.takeUnless { it == EtaQueueDelivery.AfterRun }?.wire)
        .put("following", value.following.takeIf { it.isNotEmpty() }?.let { JSONArray(it.map(EtaQueuedMessage::id)) })
        .put("attachments", JSONArray(value.attachments.map {
            JSONObject().put("name", it.name).put("type", if (it is EtaAttachment.Image) "image" else "text")
        }))).encodeToByteArray()
    if (metadata.size > DRAFT_METADATA_LIMIT) throw EtaHistoryFull()
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        output.writePart(metadata)
        for (attachment in value.attachments) {
            when (attachment) {
                is EtaAttachment.Text -> output.writePart(attachment.content.encodeToByteArray())
                is EtaAttachment.Image -> {
                    output.writePart(attachment.jpeg)
                    val source = attachment.editSource?.takeIf { it.bytes.size <= ETA_DRAFT_EDIT_SOURCE_LIMIT }
                    output.writePart(source?.bytes ?: ByteArray(0))
                    if (source != null) output.writeStrokes(source.strokes)
                }
            }
        }
        var remaining = DRAFT_QUEUE_LIMIT
        for (queued in value.messageQueue) {
            val payload = encodeEtaDraft(queued.asDraft())
            remaining -= payload.size
            if (remaining < 0) throw EtaHistoryFull()
            output.writePart(payload)
        }
    }
    if (bytes.size() > DRAFT_BODY_LIMIT - GCM_OVERHEAD) throw EtaHistoryFull()
    return bytes.toByteArray()
}

private fun decodeEtaDraft(contents: ByteArray, allowQueue: Boolean = true): EtaDraft = DataInputStream(ByteArrayInputStream(contents)).use { input ->
    val metadata = input.readPart(DRAFT_METADATA_LIMIT).decodeToString(throwOnInvalidSequence = true)
    val data = Versioned.read(metadata, DRAFT_METADATA_VERSION) { from, fields ->
        when (from) {
            DRAFT_VERSION, SINGLE_QUEUE_VERSION -> fields
            2 -> (fields as JSONObject).apply {
                if (!isNull("queued_id") && isNull("queued_delivery")) put("queued_delivery", EtaQueueDelivery.AfterRun.wire)
            }
            else -> throw IOException("Invalid Eta draft version")
        }
    } as? JSONObject ?: throw IOException("Invalid Eta draft metadata")
    val rows = data.getJSONArray("attachments")
    require(rows.length() <= ETA_ATTACHMENT_COUNT)
    val attachments = List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        val name = row.getString("name")
        when (row.getString("type")) {
            "text" -> EtaAttachment.Text(name, input.readPart(DRAFT_ATTACHMENT_TEXT_LIMIT).decodeToString(throwOnInvalidSequence = true))
            "image" -> {
                val jpeg = input.readPart(DRAFT_JPEG_LIMIT)
                val bytes = input.readPart(ETA_DRAFT_EDIT_SOURCE_LIMIT)
                EtaAttachment.Image(name, jpeg, bytes.takeIf(ByteArray::isNotEmpty)?.let { EtaImageEditSource(it, input.readStrokes()) })
            }
            else -> throw IOException("Unknown Eta draft attachment")
        }
    }
    var remaining = DRAFT_QUEUE_LIMIT
    fun readMessage(id: String, delivery: EtaQueueDelivery): EtaQueuedMessage {
        require(allowQueue)
        val bytes = input.readPart(remaining)
        remaining -= bytes.size
        val payload = decodeEtaDraft(bytes, allowQueue = false)
        return EtaQueuedMessage(id, payload.text, payload.attachments, payload.quote, delivery)
    }
    val queued = data.stringOrNull("queued_id")?.let { id ->
        val mode = data.opt("queued_delivery")
        val delivery = if (mode == null || mode == JSONObject.NULL) EtaQueueDelivery.AfterRun
            else EtaQueueDelivery.entries.firstOrNull { it.wire == mode } ?: EtaQueueDelivery.VerifyDelivery
        readMessage(id, delivery)
    }
    val following = if (data.isNull("following")) emptyList() else {
        val ids = data.getJSONArray("following")
        require(queued != null && ids.length() in 1 until ETA_FOLLOWUP_LIMIT)
        List(ids.length()) { index -> readMessage(ids.getString(index), EtaQueueDelivery.AfterRun) }
    }
    require(input.available() == 0)
    val referenceOverride = if (data.isNull("reference_override")) null else {
        data.opt("reference_override") as? Boolean ?: throw IOException("Invalid Eta draft reference choice")
    }
    EtaDraft(data.getString("text"), attachments, data.stringOrNull("profile_key"),
        if (data.isNull("local_chat")) null else decodeEtaLocalChat(data.getJSONObject("local_chat")), data.stringOrNull("workspace"),
        referenceOverride, queued, decodeEtaQuote(data.optJSONObject("quote")), following).also(::validateEtaDraft)
}

private fun JSONObject.stringOrNull(key: String): String? =
    if (isNull(key)) null else (opt(key) as? String ?: throw IOException("Invalid Eta draft $key"))

private fun DataOutputStream.writePart(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}

private fun DataInputStream.readPart(limit: Int): ByteArray {
    val length = readInt()
    require(length in 0..limit && length <= available())
    return ByteArray(length).also { readFully(it) }
}

private fun DataOutputStream.writeStrokes(strokes: List<EtaImageStroke>) {
    require(strokes.size <= ETA_IMAGE_MAX_SAVED_STROKES)
    writeInt(strokes.size)
    for (stroke in strokes) {
        require(stroke.points.size in 1..ETA_IMAGE_MAX_STROKE_POINTS)
        writeInt(stroke.points.size)
        for (point in stroke.points) {
            writeFloat(point.x)
            writeFloat(point.y)
        }
    }
}

private fun DataInputStream.readStrokes(): List<EtaImageStroke> {
    val count = readInt()
    require(count in 0..ETA_IMAGE_MAX_SAVED_STROKES)
    return List(count) {
        val points = readInt()
        require(points in 1..ETA_IMAGE_MAX_STROKE_POINTS && points <= available() / 8)
        EtaImageStroke(List(points) { EtaImagePoint(readFloat(), readFloat()) })
    }
}
