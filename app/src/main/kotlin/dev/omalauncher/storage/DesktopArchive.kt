package dev.omalauncher.storage

import dev.omalauncher.system.CountingInputStream
import dev.omalauncher.system.readUpTo
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.apache.commons.compress.archivers.zip.UnixStat
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile

internal object DesktopArchive {
    const val MAX_FILES = 4096
    const val MAX_FILE = 64L * 1024 * 1024
    const val MAX_TOTAL = 512L * 1024 * 1024
    private const val MAX_INPUT = 544L * 1024 * 1024
    private const val PREFIX = "files/"
    private const val INDEX = "inventory.sha256"

    fun write(source: File, output: OutputStream) {
        val root = source.toPath()
        require(Files.isDirectory(root, NOFOLLOW_LINKS))
        val inventory = Inventory()
        ZipOutputStream(output.buffered()).use { zip ->
            Files.walk(root).use { paths ->
                for (file in paths) {
                    if (Files.isDirectory(file, NOFOLLOW_LINKS)) continue
                    require(Files.isRegularFile(file, NOFOLLOW_LINKS))
                    val name = checkedPath(root.relativize(file).toString().replace(File.separatorChar, '/'))
                    zip.putNextEntry(ZipEntry(PREFIX + name))
                    Files.newInputStream(file, NOFOLLOW_LINKS).use { inventory.copy(name, Files.size(file), it, zip) }
                    zip.closeEntry()
                }
            }
            zip.putNextEntry(ZipEntry(INDEX))
            zip.write(inventory.bytes())
        }
    }

    fun read(input: InputStream, target: File) {
        require(Files.isDirectory(target.toPath(), NOFOLLOW_LINKS) && target.list()?.isEmpty() == true)
        val temp = File.createTempFile("desktop-", ".zip", target.absoluteFile.parentFile)
        try {
            temp.outputStream().use { out -> CountingInputStream(input) { require(it <= MAX_INPUT) }.copyTo(out) }
            val entries = directory(temp)
            ZipInputStream(temp.inputStream().buffered()).use { extract(it, entries, target) }
        } finally {
            Files.deleteIfExists(temp.toPath())
        }
    }

    private fun extract(zip: ZipInputStream, entries: List<ZipArchiveEntry>, target: File) {
        val inventory = Inventory()
        for ((i, meta) in entries.withIndex()) {
            val entry = requireNotNull(zip.nextEntry)
            val kind = meta.unixMode and UnixStat.FILE_TYPE_FLAG
            require(kind == 0 || kind == UnixStat.FILE_FLAG)
            require(!meta.isDirectory && meta.name == entry.name && meta.method == entry.method)
            require(meta.rawName.contentEquals(entry.name.encodeToByteArray()))
            if (i == entries.lastIndex) {
                require(entry.name == INDEX)
                val bytes = inventory.bytes()
                require(zip.readUpTo(bytes.size + 1).contentEquals(bytes))
            } else {
                require(entry.name.startsWith(PREFIX))
                val name = checkedPath(entry.name.removePrefix(PREFIX))
                val file = target.toPath().resolve(name)
                Files.createDirectories(file.parent)
                Files.newOutputStream(file, CREATE_NEW, NOFOLLOW_LINKS).use { inventory.copy(name, meta.size, zip, it) }
            }
            require(entry.crc == meta.crc && entry.size == meta.size && entry.compressedSize == meta.compressedSize)
        }
        require(zip.nextEntry == null)
    }

    private fun directory(file: File): List<ZipArchiveEntry> = RandomAccessFile(file, "r").use { archive ->
        val end = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
        val offset = archive.length() - end.capacity()
        archive.seek(offset)
        archive.readFully(end.array())
        require(end.getInt(0) == 0x06054b50 && end.getInt(4) == 0 && end.getShort(20).toInt() == 0)
        val count = end.getShort(10).toInt()
        require(count in 2..MAX_FILES + 1 && end.getShort(8).toInt() == count)
        val size = end.getInt(12)
        require(size in 1..5 * 1024 * 1024 && end.getInt(16) > 0 && end.getInt(16).toLong() + size == offset)
        archive.seek(offset - 20)
        require(archive.readInt() != 0x504b0607)
        archive.seek(0)
        ZipFile.builder().setSeekableByteChannel(archive.channel).setIgnoreLocalFileHeader(true).get().use { zip ->
            zip.entries.asSequence().take(count + 1).toList().also { require(it.size == count) }
        }
    }

    private fun checkedPath(name: String): String {
        require(name.encodeToByteArray(throwOnInvalidSequence = true).size in 1..1024)
        require('\\' !in name && name.getOrNull(1) != ':' && name.none(Char::isISOControl))
        val parts = name.split('/')
        require(parts.size <= 16 && parts.none { it.isEmpty() || it == "." || it == ".." })
        return name
    }

    private class Inventory {
        private val lines = StringBuilder("OML-DESKTOP 1\n")
        private var files = 0
        private var total = 0L

        fun copy(name: String, size: Long, input: InputStream, output: OutputStream) {
            require(++files <= MAX_FILES && size in 0..minOf(MAX_FILE, MAX_TOTAL - total))
            val sha = MessageDigest.getInstance("SHA-256")
            val source = CountingInputStream(DigestInputStream(input, sha)) { require(it <= size) }
            require(source.copyTo(output) == size)
            total += size
            lines.append(sha.digest().toHexString()).append('\t').append(size).append('\t').append(name).append('\n')
        }

        fun bytes(): ByteArray {
            require(files > 0)
            return lines.toString().encodeToByteArray()
        }
    }
}
