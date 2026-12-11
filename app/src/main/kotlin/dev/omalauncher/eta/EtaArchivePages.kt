package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.hex
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.Channels
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.UnixStat
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.archivers.zip.ZipMethod
import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaArchiveEntryStatus { Text, Unsupported, TooLarge }
internal enum class EtaArchiveError { Unsupported, Unreadable, Limit, Changed }
internal class EtaArchiveException(val reason: EtaArchiveError) : IOException(reason.name)
internal data class EtaArchiveRow(val path: String, val status: EtaArchiveEntryStatus)
internal data class EtaArchivePage(val attachment: EtaAttachment.Text?, val rows: List<EtaArchiveRow>, val next: EtaArchivePosition?)

private const val ARCHIVE_INPUT_LIMIT = 128 * 1024 * 1024
private const val ARCHIVE_EXPANDED_LIMIT = 512L * 1024 * 1024
private const val ZIP_DIRECTORY_LIMIT = 1024 * 1024
private const val ARCHIVE_FILE_LIMIT = 48 * 1024
private const val ARCHIVE_PAGE_LIMIT = 60 * 1024
private const val ARCHIVE_PAGE_FILES = 12
private const val MAX_ZIP_COMMENT = 65535
private const val TAR_METADATA_LIMIT = 1024 * 1024
private val unsupportedZipMethods = setOf(ZipMethod.ZSTD.code, ZipMethod.ZSTD_DEPRECATED.code, ZipMethod.XZ.code)

private class ArchiveBudget(input: InputStream, private var left: Long, private val check: () -> Unit) : FilterInputStream(input) {
    private fun consume(count: Long) {
        left -= count.coerceAtLeast(0)
        if (left < 0) throw EtaArchiveException(EtaArchiveError.Limit)
    }

    override fun read(): Int {
        check()
        return `in`.read().also { if (it >= 0) consume(1) }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        check()
        return `in`.read(buffer, offset, minOf(length.toLong(), left + 1).toInt()).also { consume(it.toLong()) }
    }

    override fun skip(count: Long): Long {
        check()
        return `in`.skip(count.coerceIn(0, left + 1)).also(::consume)
    }
}

private data class Entry(
    val path: String, val size: Long, val stamp: Long, val directory: Boolean, val regular: Boolean,
    val tarDigest: String? = null, val read: () -> ByteArray,
)

private class BoundedTar(input: InputStream) : TarArchiveInputStream(input) {
    private var headerDepth = 0
    private var metadataLeft = TAR_METADATA_LIMIT

    override fun readRecord(): ByteArray? {
        val before = bytesRead
        val record = super.readRecord()
        if (record == null && (before == 0L || bytesRead != before)) throw EtaArchiveException(EtaArchiveError.Unreadable)
        return record
    }

    override fun getNextEntry(): TarArchiveEntry? {
        if (headerDepth >= 16) throw EtaArchiveException(EtaArchiveError.Limit)
        headerDepth++
        return try {
            super.getNextEntry()
        } finally {
            headerDepth--
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val entry = currentEntry
        if (entry == null || !(entry.isPaxHeader || entry.isGlobalPaxHeader || entry.isGNULongNameEntry || entry.isGNULongLinkEntry)) {
            return super.read(buffer, offset, length)
        }
        if (entry.size > TAR_METADATA_LIMIT) throw EtaArchiveException(EtaArchiveError.Limit)
        return super.read(buffer, offset, minOf(length, metadataLeft + 1)).also { count ->
            metadataLeft -= count.coerceAtLeast(0)
            if (metadataLeft < 0) throw EtaArchiveException(EtaArchiveError.Limit)
        }
    }
}

internal fun readEtaArchivePage(input: InputStream, cacheDir: File, name: String, start: EtaArchivePosition, check: () -> Unit): EtaArchivePage {
    val source = ArchiveBudget(input, ARCHIVE_INPUT_LIMIT.toLong(), check).buffered()
    source.mark(4)
    val first = ByteArray(4)
    var length = 0
    while (length < first.size) {
        val read = source.read(first, length, first.size - length)
        if (read <= 0) break
        length += read
    }
    source.reset()
    return when {
        length == 4 && first[0] == 80.toByte() && first[1] == 75.toByte() &&
            (first[2] == 3.toByte() && first[3] == 4.toByte() || first[2] == 5.toByte() && first[3] == 6.toByte()) ->
            readZip(source, cacheDir, name, start, check)
        length >= 2 && first[0] == 0x1f.toByte() && first[1] == 0x8b.toByte() ->
            GZIPInputStream(source).use { readTar(it, name, start, check) }
        name.endsWith(".tar", ignoreCase = true) -> readTar(source, name, start, check)
        else -> throw EtaArchiveException(EtaArchiveError.Unsupported)
    }
}

private fun readZip(input: InputStream, cacheDir: File, name: String, start: EtaArchivePosition, check: () -> Unit): EtaArchivePage {
    val temp = File.createTempFile("eta-archive-", ".tmp", cacheDir)
    try {
        RandomAccessFile(temp, "rw").use { spool ->
            if (!temp.delete()) throw EtaArchiveException(EtaArchiveError.Unreadable)
            copyEtaAttachment(input, Channels.newOutputStream(spool.channel), ARCHIVE_INPUT_LIMIT, check = check)
            validateZipDirectory(spool)
            ZipFile.builder().setSeekableByteChannel(spool.channel).setIgnoreLocalFileHeader(true).get().use { zip ->
                val entries = zip.entries
                return readPage(name, start, check) {
                    if (!entries.hasMoreElements()) return@readPage null
                    val entry = entries.nextElement()
                    val kind = entry.unixMode and UnixStat.FILE_TYPE_FLAG
                    Entry(entry.name, entry.size, entry.crc, entry.isDirectory,
                        (kind == 0 || kind == UnixStat.FILE_FLAG) && !entry.isUnixSymlink &&
                            entry.method !in unsupportedZipMethods && zip.canReadEntryData(entry)) {
                        zip.getInputStream(entry).use { bytes ->
                            readEntry(bytes, entry.size, check).also { content ->
                                if (CRC32().apply { update(content) }.value != entry.crc) throw EtaArchiveException(EtaArchiveError.Unreadable)
                            }
                        }
                    }
                }
            }
        }
    } finally {
        if (temp.exists()) temp.delete()
    }
}

private fun validateZipDirectory(file: RandomAccessFile) {
    val length = file.length()
    val tail = ByteArray(minOf(length, (MAX_ZIP_COMMENT + 22).toLong()).toInt())
    file.seek(length - tail.size)
    file.readFully(tail)
    val footer = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
    fun short(offset: Int) = footer.getShort(offset).toInt() and 0xffff
    val at = (tail.size - 22 downTo 0).firstOrNull { offset ->
        footer.getInt(offset) == 0x06054b50 && offset + 22 + short(offset + 20) == tail.size
    } ?: throw EtaArchiveException(EtaArchiveError.Unreadable)
    if (short(at + 4) != 0 || short(at + 6) != 0 || short(at + 8) != short(at + 10)) {
        throw EtaArchiveException(EtaArchiveError.Unsupported)
    }
    val directorySize = footer.getInt(at + 12).toLong() and 0xffffffffL
    val directoryOffset = footer.getInt(at + 16).toLong() and 0xffffffffL
    if (short(at + 10) > ETA_ARCHIVE_ENTRY_LIMIT || directorySize > ZIP_DIRECTORY_LIMIT) {
        throw EtaArchiveException(EtaArchiveError.Limit)
    }
    if (directoryOffset + directorySize != length - tail.size + at) throw EtaArchiveException(EtaArchiveError.Unreadable)
    file.seek(0)
}

private fun readTar(input: InputStream, name: String, start: EtaArchivePosition, check: () -> Unit): EtaArchivePage {
    val digest = MessageDigest.getInstance("SHA-256")
    val expanded = ArchiveBudget(input, ARCHIVE_EXPANDED_LIMIT, check)
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    val hashed = object : DigestInputStream(expanded, digest) {
        override fun markSupported() = false
        override fun skip(count: Long): Long {
            if (count <= 0) return 0
            return read(buffer, 0, minOf(count, buffer.size.toLong()).toInt()).coerceAtLeast(0).toLong()
        }
    }
    return BoundedTar(hashed).use { tar ->
        readPage(name, start, check) {
            val entry = tar.nextEntry ?: return@readPage null
            if (!entry.isCheckSumOK) throw EtaArchiveException(EtaArchiveError.Unreadable)
            Entry(entry.name, entry.size, entry.lastModifiedTime.toMillis(), entry.isDirectory,
                entry.isFile && !entry.isLink && !entry.isSymbolicLink && !entry.isSparse && !entry.isFIFO &&
                    !entry.isCharacterDevice && !entry.isBlockDevice && tar.canReadEntryData(entry),
                digest.digest().hex()) { readEntry(tar, entry.size, check) }
        }.also { page ->
            if (page.next == null && input is GZIPInputStream) {
                while (expanded.read(buffer) >= 0) check()
            }
        }
    }
}

private fun readPage(name: String, start: EtaArchivePosition, check: () -> Unit, source: () -> Entry?): EtaArchivePage {
    val entries = mutableListOf<EtaArchiveRow>()
    val rows = JSONArray()
    val header = JSONObject().put("archive", name).put("files", rows)
    var index = 0
    var anchor = ""
    fun page(next: EtaArchivePosition? = null): EtaArchivePage {
        val suffix = "-${start.entry + 1}.txt"
        val attachment = if (entries.isEmpty()) null else EtaAttachment.Text(name.etaTextPrefix(96 - suffix.length) + suffix, header.toString())
        return EtaArchivePage(attachment, entries, next)
    }
    while (true) {
        check()
        val entry = source() ?: break
        if (index >= ETA_ARCHIVE_ENTRY_LIMIT) throw EtaArchiveException(EtaArchiveError.Limit)
        val metadata = JSONObject().put("path", entry.path).put("size", entry.size).put("stamp", entry.stamp)
            .put("directory", entry.directory).put("regular", entry.regular).putOpt("tarDigest", entry.tarDigest)
        anchor = MessageDigest.getInstance("SHA-256").digest((anchor + metadata.toString()).encodeToByteArray()).hex()
        if (index == start.entry && start.anchor != null && anchor != start.anchor) throw EtaArchiveException(EtaArchiveError.Changed)
        if (index < start.entry || entry.directory) {
            index++
            continue
        }
        val position = EtaArchivePosition(index, anchor.takeIf { index > 0 })
        if (entries.size >= ARCHIVE_PAGE_FILES) return page(position)
        val path = archivePath(entry.path)
        val status = when {
            path == null || !entry.regular || entry.size < 0 || !archiveTextType(path) -> EtaArchiveEntryStatus.Unsupported
            entry.size > ARCHIVE_FILE_LIMIT -> EtaArchiveEntryStatus.TooLarge
            else -> EtaArchiveEntryStatus.Text
        }
        val text = if (status == EtaArchiveEntryStatus.Text) {
            val content = entry.read()
            try {
                if (path != null && archiveTextType(path, content.copyOf(minOf(content.size, 16)))) etaAttachmentText(content) else null
            } catch (e: EtaAttachmentLoadException) {
                if (e.reason != EtaAttachmentFailure.Unsupported) throw e
                null
            }
        } else null
        var result = if (status == EtaArchiveEntryStatus.Text && text == null) EtaArchiveEntryStatus.Unsupported else status
        val label = path.orEmpty()
        rows.put(JSONObject().put("path", label).put("status", result.name).putOpt("text", text))
        if (header.toString().encodeToByteArray().size > ARCHIVE_PAGE_LIMIT) {
            rows.remove(rows.length() - 1)
            if (entries.isNotEmpty()) return page(position)
            result = EtaArchiveEntryStatus.TooLarge
            rows.put(JSONObject().put("path", label).put("status", result.name))
        }
        entries += EtaArchiveRow(label, result)
        index++
    }
    if (start.anchor != null && index <= start.entry) throw EtaArchiveException(EtaArchiveError.Changed)
    return page()
}

private fun archivePath(path: String): String? {
    val clean = path.removePrefix("./")
    return clean.takeIf { it.length in 1..240 && '\\' !in it && !it.startsWith('/') &&
        it.split('/').none { part -> part == "." || part == ".." || part.isEmpty() } &&
        it.codePoints().noneMatch { point -> Character.isISOControl(point) || Character.getType(point) == Character.FORMAT.toInt() } }
}

private fun archiveTextType(path: String, header: ByteArray = byteArrayOf()): Boolean = try {
    !etaRasterAttachment(null, path, header)
} catch (e: EtaAttachmentLoadException) {
    if (e.reason != EtaAttachmentFailure.Unsupported) throw e
    false
}

private fun readEntry(input: InputStream, size: Long, check: () -> Unit): ByteArray = ByteArrayOutputStream().use { bytes ->
    copyEtaAttachment(input, bytes, ARCHIVE_FILE_LIMIT, size, check)
    bytes.toByteArray()
}
