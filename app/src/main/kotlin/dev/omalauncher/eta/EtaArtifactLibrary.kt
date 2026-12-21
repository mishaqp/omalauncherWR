package dev.omalauncher.eta

import androidx.annotation.WorkerThread
import dev.omalauncher.linux.GuestFs
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaArtifactKind { File, Image, Report }

internal data class EtaArtifact(
    val id: String,
    val kind: EtaArtifactKind,
    val format: EtaArtifactFormat,
    val name: String,
    val label: String,
    val sizeBytes: Int,
    val chatId: String,
    val chatTitle: String,
    val revision: String?,
    val version: Int,
)

internal data class EtaChatFile(val artifact: EtaArtifact, val slot: Int?)

internal class EtaArtifactLibrary(
    private val vault: EtaPrivateFiles,
    private val readWorkspaceFile: (File, Int) -> ByteArray? = ::readEtaArtifactWorkspaceFile,
) {
    private data class Origin(val id: String, val title: String, val revision: String?, val scope: String)
    private data class Record(
        val artifact: EtaArtifact, val group: String, val hash: String, val blob: String,
        val scope: String? = null, val requests: List<String> = emptyList(), val slot: Int? = null,
    )
    private data class Index(val rows: List<Record>, val backfilled: List<String>)

    val changes: StateFlow<Int> get() = epoch

    @WorkerThread
    fun entries(): List<EtaArtifact> = vault.locked {
        val index = readIndex()
        val live = index.rows.mapTo(HashSet(), Record::blob)
        vault.names().asSequence().filter { it.startsWith(BLOB_PREFIX) && uuid.matches(it.removePrefix(BLOB_PREFIX)) && it !in live }
            .forEach(::forgetBlob)
        index.rows.filter { it.slot == null }.map(Record::artifact)
    }

    @WorkerThread
    fun chatFiles(chatId: String, scope: String?): Map<String, List<EtaChatFile>> = vault.locked {
        val key = scopeKey(scope)
        val links = mutableMapOf<String, MutableList<EtaChatFile>>()
        for (row in readIndex().rows) {
            if (row.artifact.chatId != chatId || row.scope != key) continue
            for (request in row.requests) links.getOrPut(request) { mutableListOf() }.add(EtaChatFile(row.artifact, row.slot))
        }
        links
    }

    @WorkerThread
    fun forgetSentTexts(chatId: String, scope: String?) = vault.locked {
        val key = scopeKey(scope)
        val index = readIndex()
        val (removed, kept) = index.rows.partition { it.slot != null && it.scope == key && it.artifact.chatId == chatId }
        if (removed.isNotEmpty()) {
            writeIndex(index.copy(rows = kept))
            removed.map(Record::blob).distinct().filter { blob -> kept.none { it.blob == blob } }.forEach(::forgetBlob)
            epoch.update { it + 1 }
        }
    }

    @WorkerThread
    fun bytes(artifact: EtaArtifact): ByteArray? = vault.locked {
        val row = readIndex().rows.firstOrNull { it.artifact.id == artifact.id } ?: return@locked null
        val size = row.artifact.sizeBytes
        vault.read(row.blob, size)?.takeIf { it.size == size && etaArtifactDigest(it) == row.hash }
    }

    @WorkerThread
    fun collectSentTexts(chatId: String, scope: String?, requestId: String, attachments: List<EtaAttachment>) {
        if (!etaConversationIdValid(chatId) || !uuid.matches(requestId)) return
        val origin = origin(chatId, null, null, scope)
        var budget = ETA_ATTACHMENT_TEXT_BYTES
        publishChanges { changed ->
            for ((slot, item) in attachments.take(ETA_ATTACHMENT_COUNT).withIndex()) {
                if (item !is EtaAttachment.Text || item.content.length > 64 * 1024) continue
                val bytes = item.content.encodeToByteArray()
                if (bytes.size > minOf(budget, 64 * 1024) || etaArtifactText(bytes) == null) continue
                budget -= bytes.size
                val label = etaAttachmentName(item.name, image = false)
                val name = if (EtaArtifactFormat.of(label)?.text == true) label else etaAttachmentName("$label.txt", image = false)
                if (save(origin, EtaArtifactKind.File, EtaArtifactFormat.of(name) ?: continue, name, label,
                        "attachment:$requestId:$slot", bytes, request = requestId, slot = slot)) changed()
            }
        }
    }

    @WorkerThread
    fun collectCompleted(
        chatId: String,
        chatTitle: String?,
        revision: String?,
        workspace: String?,
        answer: String,
        sentImages: List<EtaAttachment.Image>,
        guestFs: GuestFs? = null,
        outputPaths: List<String> = emptyList(),
        scope: String? = null,
        requestId: String? = null,
        verifiedWidgets: Map<String, String> = emptyMap(),
        expectedDigests: Map<String, String> = emptyMap(),
    ) {
        require(etaConversationIdValid(chatId))
        val origin = origin(chatId, chatTitle, revision, scope)
        publishChanges { changed ->
            if (saveReport(origin, answer)) changed()
            for (image in sentImages.take(ETA_ATTACHMENT_IMAGE_COUNT)) {
                if (saveImage(origin, image)) changed()
            }
            val turn = requestId?.takeIf(uuid::matches)
            val candidates = linkedMapOf<String, String>()
            val project = workspace?.trimEnd('/') ?: EtaWorkspace.HOME
            val tracked = outputPaths.take(ETA_ARTIFACT_LINK_LIMIT).toSet()
            for (path in tracked) {
                val widget = path.substringBeforeLast('/') == EtaWorkspace.WIDGETS && path.endsWith(".owl") &&
                    (project == EtaWorkspace.HOME || turn != null && path.substringAfterLast('/') in verifiedWidgets)
                val root = if (widget) EtaWorkspace.WIDGETS else workspace ?: continue
                etaArtifactWorkspacePath(root, path)?.let { candidates[it] = root }
            }
            if (workspace != null) for (path in etaArtifactLinkedPaths(answer)) {
                etaArtifactWorkspacePath(workspace, path)?.let { candidates.putIfAbsent(it, workspace) }
            }
            var readBudget = RUN_FILE_BYTES
            var captures = 0
            for ((path, root) in candidates.entries.take(ETA_ARTIFACT_LINK_LIMIT)) {
                val leaf = path.substringAfterLast('/')
                val format = EtaArtifactFormat.of(leaf) ?: continue
                val limit = minOf(readBudget, format.sizeLimit)
                val verified = if (turn != null && root == EtaWorkspace.WIDGETS && path == "$root/$leaf" &&
                    path in tracked) verifiedWidgets[leaf] else null
                val bytes = if (verified != null) {
                    if (!EtaOwlFiles.validName(leaf) || leaf in EtaOwlFiles.LAUNCHER_SOURCES ||
                        verified.length > 60 * 1024 || !Charsets.UTF_8.newEncoder().canEncode(verified)) continue
                    verified.encodeToByteArray().takeIf { it.size in 1..minOf(limit, 60 * 1024) } ?: continue
                } else {
                    val file = etaArtifactWorkspaceFile(guestFs ?: continue, root, path) ?: continue
                    readWorkspaceFile(file, limit)?.takeIf { it.size in 1..limit } ?: continue
                }
                readBudget -= bytes.size
                if (expectedDigests[path]?.let { it != etaRecoverySha256(bytes) } == true) continue
                if (format.matches(bytes)) {
                    val name = etaAttachmentName(leaf, image = false)
                    if (save(origin, EtaArtifactKind.File, format, name, name, path, bytes, request = turn)) changed()
                    captures++
                }
                if (captures >= RUN_FILE_LIMIT || readBudget == 0) break
            }
        }
    }

    @WorkerThread
    fun collectScreen(chatId: String, scope: String?, requestId: String, name: String, source: String) {
        if (!etaConversationIdValid(chatId) || !uuid.matches(requestId) || name != "eta-$requestId.owl" ||
            source.length > ETA_ARTIFACT_TEXT_BYTES) return
        val bytes = source.encodeToByteArray()
        if (EtaArtifactFormat.Text.matches(bytes) &&
            save(origin(chatId, null, null, scope), EtaArtifactKind.File, EtaArtifactFormat.Text, name, name,
                "${EtaWorkspace.WIDGETS}/$name", bytes, request = requestId)) epoch.update { it + 1 }
    }

    @WorkerThread
    fun backfill(archive: EtaConversationArchive, scope: String? = null) {
        val marker = scopeKey(scope)
        if (vault.locked { marker in readIndex().backfilled }) return
        publishChanges { changed ->
            for (chat in archive.conversations().take(BACKFILL_CHAT_LIMIT)) {
                val history = runCatching { archive.history(chat.id) }.getOrNull() ?: continue
                val origin = origin(chat.id, chat.title, null, scope)
                val starts = history.messages.indices.filter { index ->
                    history.messages[index].let { it.role == "user" && !it.liveClarification && !it.recoveryContinuation }
                }
                for (i in starts.indices.reversed().take(BACKFILL_TURN_LIMIT)) {
                    val turn = history.messages.subList(starts[i], starts.getOrElse(i + 1) { history.messages.size })
                    if (!history.inFlight || i != starts.lastIndex) {
                        val answer = turn.lastOrNull { it.role == "assistant" && it.text.isNotBlank() }?.text
                        if (answer != null && saveReport(origin, answer, historical = true)) changed()
                    }
                    val setId = turn.firstNotNullOfOrNull(EtaMessage::imageSetId) ?: continue
                    val images = runCatching { archive.sentImages(chat.id, setId) }.getOrNull().orEmpty()
                    for (image in images) if (saveImage(origin, image, historical = true)) changed()
                }
            }
            vault.locked {
                val index = readIndex()
                if (marker !in index.backfilled) writeIndex(index.copy(backfilled = (listOf(marker) + index.backfilled).take(BACKFILL_SCOPE_LIMIT)))
            }
        }
    }

    private fun saveImage(origin: Origin, image: EtaAttachment.Image, historical: Boolean = false): Boolean {
        val format = EtaArtifactFormat.Jpeg
        if (image.jpeg.size > 350 * 1024 || !format.matches(image.jpeg)) return false
        val name = etaAttachmentName(image.name, image = true)
        return save(origin, EtaArtifactKind.Image, format, name, name, "$name/${etaArtifactDigest(image.jpeg)}", image.jpeg, historical)
    }

    private fun saveReport(origin: Origin, answer: String, historical: Boolean = false): Boolean {
        if (answer.length > ETA_ARTIFACT_TEXT_BYTES) return false
        val text = answer.trim()
        if (!etaArtifactSubstantive(text)) return false
        val bytes = text.encodeToByteArray()
        if (!EtaArtifactFormat.Markdown.matches(bytes)) return false
        val label = text.lineSequence().take(12).filterNot { "](" in it || "file:" in it || "sandbox:" in it || "content:" in it }
            .map { artifactLabel(it.trimStart(' ', '#', '>', '*', '`'), 72) }
            .firstOrNull { it.isNotBlank() }.orEmpty()
        return save(origin, EtaArtifactKind.Report, EtaArtifactFormat.Markdown, "report.md", label,
            etaArtifactDigest(bytes), bytes, historical)
    }

    private fun save(
        origin: Origin, kind: EtaArtifactKind, format: EtaArtifactFormat, name: String, label: String,
        source: String, bytes: ByteArray, historical: Boolean = false, request: String? = null, slot: Int? = null,
    ): Boolean = vault.locked {
        val index = readIndex()
        val hash = etaArtifactDigest(bytes)
        val group = etaArtifactDigest("${origin.scope}\u0000${origin.id}\u0000${kind.name}\u0000$source".encodeToByteArray())
        val versions = index.rows.filter { it.group == group }
        val duplicate = versions.firstOrNull { it.hash == hash }
        if (duplicate != null) {
            val link = request != null && request !in duplicate.requests
            if (!link && (duplicate.artifact.revision != null || origin.revision == null || historical)) return@locked false
            val updated = duplicate.copy(
                artifact = duplicate.artifact.copy(chatTitle = origin.title, revision = duplicate.artifact.revision ?: origin.revision),
                scope = origin.scope, requests = (listOfNotNull(request) + duplicate.requests).distinct().take(REQUEST_LIMIT),
            )
            writeIndex(index.copy(rows = listOf(updated) + index.rows.filterNot { it == duplicate }))
            return@locked true
        }
        if (historical && index.rows.size >= RECORD_LIMIT) return@locked false
        val known = index.rows.firstOrNull { it.hash == hash }
        val blob = known?.blob ?: BLOB_PREFIX + UUID.randomUUID()
        val version = (versions.maxOfOrNull { it.artifact.version } ?: 0) + 1
        val artifact = EtaArtifact(UUID.randomUUID().toString(), kind, format, name, label, bytes.size, origin.id,
            origin.title, origin.revision, version)
        val item = Record(artifact, group, hash, blob, origin.scope, listOfNotNull(request), slot)
        val rows = if (historical) index.rows + item else listOf(item) + index.rows
        val seen = HashSet<String>()
        var storedBytes = 0
        val next = rows.take(RECORD_LIMIT).takeWhile { row ->
            if (seen.add(row.blob)) storedBytes += row.artifact.sizeBytes
            storedBytes <= STORE_LIMIT_BYTES
        }
        if (item !in next) return@locked false
        if (known == null) vault.write(blob, bytes)
        try {
            writeIndex(index.copy(rows = next))
        } catch (failure: Exception) {
            if (known == null) forgetBlob(blob)
            throw failure
        }
        val live = next.mapTo(HashSet(), Record::blob)
        index.rows.asSequence().map(Record::blob).distinct().filter { it !in live }.forEach(::forgetBlob)
        true
    }

    private fun forgetBlob(name: String) {
        try {
            vault.delete(name)
        } catch (_: Exception) {
        }
    }

    private fun origin(id: String, title: String?, revision: String?, scope: String?) = Origin(
        id, artifactLabel(title.orEmpty(), 96), revision?.takeIf { it == "original" || uuid.matches(it) }, scopeKey(scope),
    )

    private fun scopeKey(scope: String?) = etaArtifactDigest((if (scope == null) "main" else "target\u0000$scope").encodeToByteArray())

    private fun writeIndex(index: Index) {
        val data = JSONObject().put("backfilled", JSONArray(index.backfilled)).put("items", JSONArray(index.rows.map { row ->
            val artifact = row.artifact
            JSONObject().put("id", artifact.id).put("kind", artifact.kind.name).put("format", artifact.format.name)
                .put("name", artifact.name).put("label", artifact.label).put("size", artifact.sizeBytes)
                .put("chat", artifact.chatId).put("title", artifact.chatTitle).put("revision", artifact.revision)
                .put("version", artifact.version).put("group", row.group).put("hash", row.hash).put("blob", row.blob)
                .putOpt("scope", row.scope).put("requests", JSONArray(row.requests)).putOpt("slot", row.slot)
        }))
        val bytes = Versioned.write(SCHEMA, data).encodeToByteArray()
        if (bytes.size > INDEX_LIMIT) throw IOException("Artifact index is too large")
        vault.write(INDEX_NAME, bytes)
    }

    private fun readIndex(): Index {
        val bytes = vault.read(INDEX_NAME, INDEX_LIMIT) ?: return Index(emptyList(), emptyList())
        val data = Versioned.read(bytes.decodeToString(), SCHEMA) as? JSONObject ?: throw IOException("Unreadable artifact index")
        val items = data.getJSONArray("items")
        if (items.length() > RECORD_LIMIT) throw IOException("Artifact index has too many entries")
        return Index(items.mapObjects(::readRecord), data.optJSONArray("backfilled")?.let { values ->
            (0 until minOf(values.length(), BACKFILL_SCOPE_LIMIT)).mapNotNull { i -> values.optString(i).takeIf(digest::matches) }
        }.orEmpty())
    }

    private fun readRecord(row: JSONObject): Record? {
        val id = row.getString("id")
        val kind = EtaArtifactKind.valueOf(row.getString("kind"))
        val format = EtaArtifactFormat.valueOf(row.getString("format"))
        val storedName = row.getString("name")
        if (storedName.length > 96 || EtaArtifactFormat.of(storedName) != format) return null
        val stem = storedName.substringBeforeLast('.').trimAttachmentStemEnd()
        val name = "$stem.${storedName.substringAfterLast('.')}"
        val size = row.getInt("size")
        val chatId = row.getString("chat")
        val version = row.getInt("version")
        val group = row.getString("group")
        val hash = row.getString("hash")
        val blob = row.getString("blob")
        if (!uuid.matches(id) || !etaConversationIdValid(chatId) || !digest.matches(group) || !digest.matches(hash) ||
            !blob.startsWith(BLOB_PREFIX) || !uuid.matches(blob.removePrefix(BLOB_PREFIX)) ||
            size !in 1..format.sizeLimit || version !in 1 until Int.MAX_VALUE ||
            name != etaAttachmentName(name, image = false)) return null
        val revision = (row.opt("revision") as? String)?.takeIf { it == "original" || uuid.matches(it) }
        val item = EtaArtifact(id, kind, format, name, artifactLabel(row.optString("label"), 96), size,
            chatId, artifactLabel(row.optString("title"), 96), revision, version)
        val requests = row.optJSONArray("requests")?.let { values ->
            (0 until minOf(values.length(), REQUEST_LIMIT)).mapNotNull { i -> values.optString(i).takeIf(uuid::matches) }
        }.orEmpty()
        val slot = if (row.has("slot")) row.optInt("slot", -1).takeIf { it in 0 until ETA_ATTACHMENT_COUNT } ?: return null else null
        return Record(item, group, hash, blob, row.optString("scope").takeIf(digest::matches), requests, slot)
    }

    private inline fun publishChanges(block: (() -> Unit) -> Unit) {
        var changed = false
        try {
            block { changed = true }
        } finally {
            if (changed) epoch.update { it + 1 }
        }
    }

    private companion object {
        const val INDEX_NAME = "artifact-index-v1"
        const val BLOB_PREFIX = "artifact-blob-"
        const val SCHEMA = 1
        const val INDEX_LIMIT = 256 * 1024
        const val RECORD_LIMIT = 96
        const val REQUEST_LIMIT = 12
        const val STORE_LIMIT_BYTES = 48 * 1024 * 1024
        const val RUN_FILE_BYTES = 12 * 1024 * 1024
        const val RUN_FILE_LIMIT = 5
        const val BACKFILL_CHAT_LIMIT = 6
        const val BACKFILL_TURN_LIMIT = 3
        const val BACKFILL_SCOPE_LIMIT = 64
        val uuid = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        val digest = Regex("[0-9a-f]{64}")
        val epoch = MutableStateFlow(0)
    }
}

private fun etaArtifactDigest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

private fun artifactLabel(value: String, limit: Int): String = value.etaTextPrefix(limit).lineSequence().firstOrNull().orEmpty()
    .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.trim()

private val reportLine = Regex("""^(?:#{1,6}\s+|[-*+]\s+|\d+\.\s+|\x60{3}|~{3}|\|)""")

private fun etaArtifactSubstantive(text: String): Boolean {
    if (text.length >= 140) return true
    val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    if (lines.size >= 2 && text.length >= 24 && lines.any(reportLine::containsMatchIn)) return true
    if (lines.size >= 3 && text.length >= 50) return true
    return text.length >= 45 && text.count { char ->
        char in '\u3040'..'\u30ff' || char in '\u3400'..'\u9fff' || char in '\uac00'..'\ud7af'
    } * 2 >= text.length
}
