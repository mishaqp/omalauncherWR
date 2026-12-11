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

internal data class EtaArchiveDocument(val uri: String, val name: String, val next: EtaArchivePosition? = EtaArchivePosition()) {
    init {
        require(uri.startsWith("content://") && uri.length in 11..4096 && uri.none(Char::isISOControl))
        require(name.isNotEmpty() && name == etaAttachmentName(name, image = false))
    }
}

internal const val ETA_ARCHIVE_ENTRY_LIMIT = 8192
private const val ARCHIVE_DOCUMENT_LIMIT = 16 * 1024
private val archiveAnchor = Regex("[0-9a-f]{64}")

internal class EtaArchiveDocuments(private val files: EtaPrivateFiles) {
    fun load(sessionId: String): EtaArchiveDocument? = files.locked { read(sessionId) }

    fun select(sessionId: String, document: EtaArchiveDocument) = files.locked { write(sessionId, document) }

    fun forget(sessionId: String) = files.locked { files.delete(filename(sessionId)) }

    fun advance(sessionId: String, expected: EtaArchiveDocument, next: EtaArchivePosition?): EtaArchiveDocument? = files.locked {
        if (read(sessionId) != expected) return@locked null
        expected.copy(next = next).also { write(sessionId, it) }
    }

    private fun filename(sessionId: String): String {
        require(etaConversationIdValid(sessionId))
        return "document-$sessionId.bin"
    }

    private fun read(sessionId: String): EtaArchiveDocument? {
        val data = files.read(filename(sessionId), ARCHIVE_DOCUMENT_LIMIT) ?: return null
        val json = Versioned.read(data.decodeToString(throwOnInvalidSequence = true), 1) as? JSONObject
            ?: throw IOException("Invalid archive document")
        val next = json.optJSONObject("next")?.let { row ->
            EtaArchivePosition(row.getInt("entry"), row.optString("anchor").ifEmpty { null })
        }
        return EtaArchiveDocument(json.getString("uri"), json.getString("name"), next)
    }

    private fun write(sessionId: String, document: EtaArchiveDocument) {
        val next = document.next?.let { JSONObject().put("entry", it.entry).putOpt("anchor", it.anchor) } ?: JSONObject.NULL
        val data = Versioned.write(1, JSONObject().put("uri", document.uri).put("name", document.name).put("next", next)).encodeToByteArray()
        require(data.size < ARCHIVE_DOCUMENT_LIMIT)
        files.write(filename(sessionId), data)
    }
}
