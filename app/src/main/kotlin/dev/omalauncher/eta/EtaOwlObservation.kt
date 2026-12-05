package dev.omalauncher.eta

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ

internal data class EtaOwlObservation(
    val diskSha: String? = null,
    val stamp: Long? = null,
    val launcher: String = "not_current",
    val preview: String = "unverified",
    val pixels: Pair<Int, Int>? = null,
    val previewName: String? = null,
    val reason: String? = null,
)

private val owlDigest = Regex("[0-9a-f]{64}")
private val owlPreviewSize = Regex("[1-9][0-9]{0,4}x[1-9][0-9]{0,4}")

internal fun etaObserveOwl(directory: File, name: String, sha: String): EtaOwlObservation {
    require(EtaOwlFiles.validName(name) && owlDigest.matches(sha)) { "Use the exact OWL file and SHA-256 from the save receipt." }
    val path = directory.toPath().resolve(name)
    val observed = try {
        val stamp = Files.getLastModifiedTime(path, NOFOLLOW_LINKS).toMillis()
        val actual = EtaOwlFiles(directory, name).read(name).sha
        if (Files.getLastModifiedTime(path, NOFOLLOW_LINKS).toMillis() != stamp) return EtaOwlObservation()
        EtaOwlObservation(diskSha = actual, stamp = stamp)
    } catch (_: IOException) {
        return EtaOwlObservation()
    } catch (_: IllegalArgumentException) {
        return EtaOwlObservation()
    } catch (_: SecurityException) {
        return EtaOwlObservation()
    }
    if (observed.diskSha != sha) return observed
    val pending = observed.copy(launcher = "pending", preview = "pending")
    val check = artifactBytes(path.resolveSibling(".check").resolve("$name.txt"), 4096) ?: return pending
    val lines = check.toString(Charsets.UTF_8).lines()
    if (lines.firstOrNull() != "sha256 $sha") return pending
    when (lines.getOrNull(1)) {
        "result error" -> return observed.copy(launcher = "error")
        "result ok" -> Unit
        else -> return pending
    }
    val loaded = pending.copy(launcher = "loaded")
    val skip = "preview-skipped $sha "
    val preview = "preview $sha "
    val line = lines.drop(2).singleOrNull { it.startsWith(preview) || it.startsWith(skip) } ?: return loaded
    if (line.startsWith(skip)) return loaded.copy(preview = "skipped", reason = line.removePrefix(skip).take(200))
    val dimensions = line.removePrefix(preview).split(' ')
    if (dimensions.size != 2 || !dimensions.all(owlPreviewSize::matches)) return loaded
    val (width, height) = dimensions.last().split('x').map(String::toInt)
    val file = "$name.png"
    val header = artifactBytes(path.resolveSibling(".preview").resolve(file), 24, prefix = true) ?: return loaded
    val png = ByteBuffer.wrap(header)
    if (png.long != PNG_SIGNATURE || png.int != 13 || png.int != IHDR || png.int != width || png.int != height) return loaded
    return loaded.copy(preview = "available", pixels = width to height, previewName = file)
}

private const val PNG_SIGNATURE = -0x76afb1b8f2f5e5f6L
private const val IHDR = 0x49484452

private fun artifactBytes(file: Path, limit: Int, prefix: Boolean = false): ByteArray? {
    return try {
        if (!Files.isDirectory(file.parent, NOFOLLOW_LINKS) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return null
        Files.newByteChannel(file, READ, NOFOLLOW_LINKS).use { channel ->
            val length = channel.size()
            if (if (prefix) length < limit else length !in 1..limit.toLong()) return null
            val bytes = ByteArray(if (prefix) limit else length.toInt())
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) if (channel.read(buffer) <= 0) return null
            if (!prefix && length != channel.size()) return null
            bytes
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}
