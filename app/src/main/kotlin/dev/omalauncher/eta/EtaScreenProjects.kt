package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.json.JSONObject

internal fun etaLatestScreen(rows: List<EtaMessage>): String? {
    for ((request, reply) in rows.takeLast(16).zipWithNext().asReversed()) {
        val id = request.requestId ?: continue
        if (request.role != "user" || id == "legacy" || !etaConversationIdValid(id)) continue
        val name = "eta-$id.owl"
        if (reply.role == "assistant" && name in reply.text) return name
    }
    return null
}

internal fun etaScreenRequestId(name: String): String {
    val id = name.removePrefix("eta-").removeSuffix(".owl")
    require("eta-$id.owl" == name && id != "legacy" && etaConversationIdValid(id))
    return id
}

internal data class EtaScreenRecord(
    val source: String, val request: String, val referenceSha: String, val previewSha: String,
    val checked: Boolean, val publishing: String? = null,
) {
    fun matches(image: EtaAttachment.Image) = etaRecoverySha256(image.jpeg) == referenceSha

    fun restore(preview: EtaWidgetPreview, image: EtaAttachment.Image?): EtaReviewedScreen {
        require(!preview.likelyEmpty && preview.sha == etaRecoverySha256(source.toByteArray()))
        return EtaReviewedScreen(source, preview, checked && image != null && matches(image) &&
            etaRecoverySha256(preview.image.jpeg) == previewSha)
    }
}

internal class EtaScreenProjects(private val files: EtaPrivateFiles, private val directory: File) {
    private fun write(id: String, record: EtaScreenRecord) {
        require(etaConversationIdValid(id))
        val data = JSONObject().put("chat", id).put("source", record.source).put("request", record.request)
            .put("reference", record.referenceSha).put("preview", record.previewSha).put("checked", record.checked)
            .putOpt("publishing", record.publishing)
        val bytes = Versioned.write(1, data).toByteArray()
        require(bytes.size <= MAX_BYTES)
        files.write("$id.json", bytes)
    }

    fun save(id: String, request: String, image: EtaAttachment.Image, candidate: EtaReviewedScreen): EtaScreenRecord = files.locked {
        require(request.etaPromptFits() && !candidate.preview.likelyEmpty &&
            candidate.preview.sha == etaRecoverySha256(candidate.source.toByteArray()))
        val record = EtaScreenRecord(candidate.source, request, etaRecoverySha256(image.jpeg),
            etaRecoverySha256(candidate.preview.image.jpeg), candidate.checked)
        write(id, record)
        record
    }

    fun saveCopy(id: String, request: String, candidate: EtaReviewedScreen): EtaScreenRecord = files.locked {
        require(load(id) == null && request.etaPromptFits() && !candidate.preview.likelyEmpty &&
            candidate.preview.sha == etaRecoverySha256(candidate.source.toByteArray()))
        val record = EtaScreenRecord(candidate.source, request, "", etaRecoverySha256(candidate.preview.image.jpeg), false)
        write(id, record)
        record
    }

    fun clear(id: String) = files.locked { files.delete("$id.json") }

    fun load(id: String): EtaScreenRecord? = files.locked {
        require(etaConversationIdValid(id))
        val bytes = files.read("$id.json", MAX_BYTES) ?: return@locked null
        val row = Versioned.read(bytes.decodeToString(throwOnInvalidSequence = true), 1) as JSONObject
        require(row.opt("chat") == id && row.getString("request").etaPromptFits())
        val publishing = (row.opt("publishing") as? String)?.also {
            etaScreenRequestId(it)
        }
        EtaScreenRecord(row.getString("source"), row.getString("request"), row.getString("reference"),
            row.getString("preview"), row.getBoolean("checked"), publishing)
    }

    fun installed(record: EtaScreenRecord): String? {
        val name = record.publishing ?: return null
        if (Files.notExists(directory.toPath().resolve(name), NOFOLLOW_LINKS)) return null
        check(EtaOwlFiles(directory, name).read(name).sha == etaRecoverySha256(record.source.toByteArray()))
        return name
    }

    fun install(id: String, record: EtaScreenRecord, candidate: EtaReviewedScreen): String = synchronized(EtaOwlFiles.publishLock) {
        require(record.source == candidate.source && !candidate.preview.likelyEmpty &&
            etaRecoverySha256(candidate.source.toByteArray()) == candidate.preview.sha && load(id) == record)
        installed(record)?.let { return@synchronized it }
        val destination = EtaOwlFiles(directory, null)
        val name = destination.creationFile
        val pending = record.copy(publishing = name)
        destination.save(name, record.source, null) {
            files.locked {
                require(load(id) == record)
                write(id, pending)
            }
        }
        checkNotNull(installed(pending))
    }

    private companion object {
        const val MAX_BYTES = 640 * 1024
    }
}
