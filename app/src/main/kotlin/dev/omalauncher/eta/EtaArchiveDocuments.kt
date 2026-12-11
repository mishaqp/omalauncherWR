package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import java.io.IOException
import org.json.JSONObject

internal data class EtaArchivePosition(val entry: Int = 0, val anchor: String? = null) {
    init {
        require(entry in 0..ETA_ARCHIVE_ENTRY_LIMIT)
        require(if (entry == 0) anchor == null else anchor?.matches(archiveAnchor) == true)
    }
}

internal data class EtaArchiveDocument(
    val uri: String,
    val name: String,
    val next: EtaArchivePosition? = EtaArchivePosition(),
    val ownsReadGrant: Boolean = false,
) {
    init {
        require(uri.startsWith("content://") && uri.length in 11..4096 && uri.none(Char::isISOControl))
        require(name.isNotEmpty() && name == etaAttachmentName(name, image = false))
    }
}

internal const val ETA_ARCHIVE_ENTRY_LIMIT = 8192
private const val ARCHIVE_DOCUMENT_LIMIT = 16 * 1024
private val archiveAnchor = Regex("[0-9a-f]{64}")

internal class EtaArchiveDocuments(
    private val files: EtaPrivateFiles,
    private val allFiles: EtaPrivateFiles = files,
    private val takeReadGrant: (String) -> Boolean = { false },
    private val releaseReadGrant: (String) -> Unit = {},
) {
    fun load(sessionId: String): EtaArchiveDocument? = files.locked { read(sessionId) }

    fun select(sessionId: String, document: EtaArchiveDocument): EtaArchiveDocument = files.locked {
        val old = previous(sessionId)
        val acquired = takeReadGrant(document.uri)
        val selected = document.copy(ownsReadGrant = acquired || hasReference(document.uri, ownedOnly = true))
        try {
            write(sessionId, selected)
        } catch (e: Exception) {
            if (acquired) releaseUnused(selected)
            throw e
        }
        if (old?.uri != selected.uri) releaseUnused(old)
        selected
    }

    fun forget(sessionId: String) = files.locked {
        val old = previous(sessionId)
        files.delete(filename(sessionId))
        releaseUnused(old)
    }

    fun advance(sessionId: String, expected: EtaArchiveDocument, next: EtaArchivePosition?): EtaArchiveDocument? = files.locked {
        if (read(sessionId) != expected) return@locked null
        expected.copy(next = next, ownsReadGrant = next != null && expected.ownsReadGrant).also {
            write(sessionId, it)
            if (next == null) releaseUnused(expected)
        }
    }

    private fun previous(sessionId: String): EtaArchiveDocument? = try {
        read(sessionId)
    } catch (_: Exception) {
        null
    }

    private fun hasReference(uri: String, ownedOnly: Boolean): Boolean = allFiles.names().any { name ->
        val document = try {
            allFiles.read(name, ARCHIVE_DOCUMENT_LIMIT)?.let(::decode)
        } catch (_: Exception) {
            return@any !ownedOnly
        }
        document != null && document.next != null && document.uri == uri && (!ownedOnly || document.ownsReadGrant)
    }

    private fun releaseUnused(document: EtaArchiveDocument?) {
        if (document?.ownsReadGrant != true) return
        try {
            if (!hasReference(document.uri, ownedOnly = false)) releaseReadGrant(document.uri)
        } catch (_: Exception) {
            return
        }
    }

    private fun filename(sessionId: String): String {
        require(etaConversationIdValid(sessionId))
        return "document-$sessionId.bin"
    }

    private fun read(sessionId: String): EtaArchiveDocument? {
        val data = files.read(filename(sessionId), ARCHIVE_DOCUMENT_LIMIT) ?: return null
        return decode(data)
    }

    private fun decode(data: ByteArray): EtaArchiveDocument {
        val json = Versioned.read(data.decodeToString(throwOnInvalidSequence = true), 1) as? JSONObject
            ?: throw IOException("Invalid archive document")
        val next = json.optJSONObject("next")?.let { row ->
            EtaArchivePosition(row.getInt("entry"), row.optString("anchor").ifEmpty { null })
        }
        return EtaArchiveDocument(json.getString("uri"), json.getString("name"), next, json.optBoolean("ownsReadGrant"))
    }

    private fun write(sessionId: String, document: EtaArchiveDocument) {
        val next = document.next?.let { JSONObject().put("entry", it.entry).putOpt("anchor", it.anchor) } ?: JSONObject.NULL
        val data = Versioned.write(1, JSONObject().put("uri", document.uri).put("name", document.name).put("next", next)
            .put("ownsReadGrant", document.ownsReadGrant)).encodeToByteArray()
        require(data.size < ARCHIVE_DOCUMENT_LIMIT)
        files.write(filename(sessionId), data)
    }
}
