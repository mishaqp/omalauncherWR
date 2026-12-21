package dev.omalauncher.eta

import android.graphics.ImageDecoder
import dev.omalauncher.backup.NotABackup
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.json.JSONObject

private val projectName = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\\.json")

private fun checkWorkshopBitmap(bytes: ByteArray) {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        require(info.mimeType == "image/jpeg" || info.mimeType == "image/png")
        require(info.size.width in 1..ETA_ATTACHMENT_IMAGE_EDGE && info.size.height in 1..ETA_ATTACHMENT_IMAGE_EDGE)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }.recycle()
}

private fun EtaWorkshopProject.images(): Map<String, EtaWorkshopImageRef> {
    require(assets.distinctBy { it.id }.size == assets.size && messages.all { assets.containsAll(it.projectImages) })
    val refs = assets + messages.flatMap { it.images }
    require(refs.all { etaWorkshopImageId(it.id) && '/' !in it.name && '\\' !in it.name })
    return refs.associateBy { "$id-${it.id}.image" }
}

internal class EtaBackupWorkshop(
    filesDir: File,
    etaDir: File,
    private val media: EtaPrivateFiles,
    private val checkImage: (ByteArray) -> Unit = ::checkWorkshopBitmap,
) {
    private val folder = File(filesDir, ETA_WORKSHOP_DIR)
    private val images = File(etaDir, ETA_WORKSHOP_MEDIA)
    private val current = EtaWorkshopFiles(folder, File(filesDir, "widgets"), media)

    private class Budget {
        private var projects = 0
        private var total = 0L

        fun include(size: Int) {
            require(size in 1..(8 shl 20))
            total += size
            require(++projects <= 1024 && total <= (32L shl 20)) { "OWL projects exceed the backup limit." }
        }
    }

    private fun File.regularFiles(): List<File> =
        if (Files.isDirectory(toPath(), NOFOLLOW_LINKS)) listFiles().orEmpty().filter { Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }
        else emptyList()

    fun size() = folder.regularFiles().filter { projectName.matches(it.name) }.sumOf(File::length) +
        images.regularFiles().filter { it.extension == "image" }.sumOf(File::length)

    fun export(emit: (String, Long, ByteArray) -> Unit) {
        require(!Files.isSymbolicLink(folder.toPath()) && !Files.isSymbolicLink(images.toPath()))
        val budget = Budget()
        for (file in folder.regularFiles().filter { projectName.matches(it.name) }) {
            val saved = requireNotNull(current.open(file.nameWithoutExtension)) { "Cannot read an OWL project." }
            val draft = if (saved.pending) saved.withMessage(EtaWorkshopMessageKind.Interrupted) else saved
            val project = draft.copy(model = null, publishedSha = null, installed = null, pending = false, usage = EtaWorkshopUsage())
            val bytes = project.encode().toString().toByteArray()
            budget.include(bytes.size)
            emit("$ETA_WORKSHOP_DIR/${file.name}", file.lastModified(), bytes)
            for ((name, ref) in project.images()) {
                require(!Files.isSymbolicLink(File(images, name).toPath()))
                emit("$ETA_WORKSHOP_DIR/$name", 0L, current.readImage(project.id, ref))
            }
        }
    }

    private data class Pending(
        val project: EtaWorkshopProject,
        val modified: Long,
        val local: Boolean,
        val missing: MutableMap<String, EtaWorkshopImageRef> = project.images().toMutableMap(),
    )

    inner class Restore(destination: File, stagedMedia: EtaPrivateFiles) {
        private val staged = File(destination, ETA_WORKSHOP_DIR)
        private val output = EtaWorkshopFiles(staged, File(destination, "widgets"), stagedMedia)
        private val localImages = media.names().toHashSet()
        private val budget = Budget()
        private var pending: Pending? = null

        fun add(name: String, time: Long, bytes: ByteArray) {
            try {
                val previous = pending
                if (previous == null) {
                    require(projectName.matches(name))
                    budget.include(bytes.size)
                    val data = JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
                    require(!data.has("model") && !data.has("published") && !data.has("installed") &&
                        !data.has("usage") && !data.getBoolean("pending"))
                    val project = EtaWorkshopProject.decode(name.removeSuffix(".json"), data)
                    require(data.toString() == project.encode().toString())
                    val local = Files.exists(File(folder, name).toPath(), NOFOLLOW_LINKS)
                    pending = Pending(project, time, local)
                } else {
                    val ref = requireNotNull(previous.missing.remove(name))
                    val image = EtaWorkshopImage.imported(ref.name, bytes)
                    require(image.ref == ref)
                    if (!previous.local) {
                        require(name !in localImages)
                        checkImage(bytes)
                        output.writeImage(previous.project.id, image)
                    }
                }
                val record = requireNotNull(pending)
                if (record.missing.isEmpty()) {
                    if (!record.local) save(record)
                    pending = null
                }
            } catch (e: StackOverflowError) {
                throw NotABackup(e)
            }
        }

        private fun save(record: Pending) {
            val project = record.project
            if (project.source.isNotEmpty()) output.check(project)
            for (revision in project.revisions) output.check(project, revision.source)
            output.save(project)
            if (record.modified in 1..System.currentTimeMillis()) File(staged, "${project.id}.json").setLastModified(record.modified)
        }

        fun finish() {
            if (pending != null) throw NotABackup()
        }
    }
}
