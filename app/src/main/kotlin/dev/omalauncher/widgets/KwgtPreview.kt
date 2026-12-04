package dev.omalauncher.widgets

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID
import java.util.zip.CRC32

internal class KwgtPreviewProblem(val status: String) : IOException(status)

internal data class KwgtPreviewPreset(val archive: File, val label: String, val marker: String)

internal fun confirmedPreviewPreset(id: Int, state: KwgtWidgetState, archives: List<File>): KwgtPreviewPreset? {
    val marker = state.title ?: return null
    val archive = activeKwgtArchive(archives, id, state) ?: return null
    val label = KwgtDraft.displayTitle(marker, archive.name)
    return if (label == marker) null else KwgtPreviewPreset(archive, label, marker)
}

internal class KwgtPreviewImage(val bytes: ByteArray, val width: Int, val height: Int)

internal fun readKwgtPreview(input: InputStream, size: Long): KwgtPreviewImage {
    if (size < 0) throw KwgtPreviewProblem("unsupported_stream")
    if (size > 2L * 1024 * 1024) throw KwgtPreviewProblem("too_large")
    if (size < 57) throw KwgtPreviewProblem("invalid_png")
    val bytes = ByteArray(size.toInt())
    try {
        DataInputStream(input).readFully(bytes)
    } catch (_: EOFException) {
        throw KwgtPreviewProblem("invalid_png")
    }
    if (input.read() != -1) throw KwgtPreviewProblem("changed_while_reading")
    val data = ByteBuffer.wrap(bytes)
    if (data.long != -0x76afb1b8f2f5e5f6L) throw KwgtPreviewProblem("invalid_png")
    var width = 0
    var height = 0
    var compressed = false
    val crc = CRC32()
    while (data.remaining() >= 12) {
        val length = data.int
        if (length < 0 || length > data.remaining() - 8) break
        val start = data.position()
        val type = data.int
        crc.reset()
        crc.update(bytes, start, 4 + length)
        data.position(start + 4 + length)
        if (data.int != crc.value.toInt()) break
        if (width == 0) {
            if (type != 0x49484452 || length != 13) break
            width = data.getInt(start + 4)
            height = data.getInt(start + 8)
            if (width !in 1..4096 || height !in 1..4096 || width.toLong() * height > 4_194_304) throw KwgtPreviewProblem("invalid_dimensions")
        } else when (type) {
            0x49484452 -> break
            0x49444154 -> if (length > 0) compressed = true
            0x49454E44 -> {
                if (compressed && length == 0 && !data.hasRemaining()) return KwgtPreviewImage(bytes, width, height)
                break
            }
        }
    }
    throw KwgtPreviewProblem("invalid_png")
}

internal class KwgtPreviewFiles(private val privateDir: File, private val guestDir: File) {
    private var last: File? = null

    @Synchronized
    fun publish(id: Int, preview: KwgtPreviewImage): File {
        require(id > 0)
        if (!Files.isDirectory(guestDir.toPath(), NOFOLLOW_LINKS)) throw KwgtPreviewProblem("guest_unavailable")
        val temp = Files.createTempFile(privateDir.toPath(), "kwgt-preview-", ".tmp")
        val next = File(guestDir, "omalauncher-kwgt-preview-$id-${UUID.randomUUID()}.png")
        try {
            Files.write(temp, preview.bytes)
            Files.move(temp, next.toPath(), ATOMIC_MOVE)
            try {
                last?.let(::removeFile)
            } catch (e: IOException) {
                removeFile(next)
                throw e
            }
            last = next
            return next
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    @Synchronized
    fun discard(file: File) {
        if (last == file) {
            removeFile(file)
            last = null
        }
    }

    private fun removeFile(file: File) {
        val path = file.toPath()
        if (Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) Files.deleteIfExists(path)
    }
}
