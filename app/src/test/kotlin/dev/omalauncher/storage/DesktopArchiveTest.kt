package dev.omalauncher.storage

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.apache.commons.compress.archivers.zip.UnixStat
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val inventory = "OML-DESKTOP 1\n$hash\t3\thome\n"

    private fun archive(vararg entries: Pair<String, String>, link: String? = null): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipArchiveOutputStream(bytes).use { zip ->
            for ((name, content) in entries) {
                val entry = ZipArchiveEntry(name)
                if (name == link) entry.unixMode = UnixStat.LINK_FLAG or 0x1ff
                zip.putArchiveEntry(entry)
                zip.write(content.encodeToByteArray())
                zip.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun rejected(block: () -> Unit) {
        val failure = runCatching(block).exceptionOrNull()
        assertTrue("Unexpected result: $failure", failure is IllegalArgumentException || failure is IOException)
    }

    private fun invalid(bytes: ByteArray) {
        val dir = tmp.newFolder()
        rejected { DesktopArchive.read(bytes.inputStream(), dir) }
    }

    @Test fun roundTripNestedBinaryUnicodeAndEmptyFiles() {
        val source = tmp.newFolder()
        val target = tmp.newFolder()
        val name = "themes/夜/backgrounds/1 🌙.png"
        val content = ByteArray(150_000) { it.toByte() }
        File(source, name).apply { parentFile?.mkdirs() }.writeBytes(content)
        File(source, "empty").writeBytes(byteArrayOf())
        val bytes = ByteArrayOutputStream()
        DesktopArchive.write(source, bytes)
        DesktopArchive.read(bytes.toByteArray().inputStream(), target)
        assertArrayEquals(content, File(target, name).readBytes())
        assertEquals(0, File(target, "empty").readBytes().size)
        assertEquals(setOf("themes", "empty"), target.list()!!.toSet())
        assertEquals(setOf(source, target), tmp.root.listFiles()!!.toSet())
    }

    @Test fun receiptMatchesShortReadsAndLeavesClosingTheProviderToTheCaller() {
        val source = tmp.newFolder()
        File(source, "home").writeBytes(kotlin.random.Random(1).nextBytes(32_768))
        val output = object : ByteArrayOutputStream() {
            var closes = 0
            override fun close() { closes++ }
        }
        val receipt = output.use { DesktopArchive.write(source, it) }
        assertEquals(1, output.closes)
        val input = object : ByteArrayInputStream(output.toByteArray()) {
            var closes = 0
            override fun close() { closes++ }
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 7))
        }
        assertTrue(input.use { receipt.matches(it) })
        assertEquals(1, input.closes)
    }

    @Test fun receiptCoversTheEntireZipAndStopsAfterOneExtraByte() {
        val source = tmp.newFolder()
        File(source, "home").writeText("abc")
        val output = ByteArrayOutputStream()
        val receipt = output.use { DesktopArchive.write(source, it) }
        val bytes = output.toByteArray()
        assertTrue(receipt.matches(bytes.inputStream()))
        assertFalse(receipt.matches(bytes.copyOf(bytes.size - 1).inputStream()))
        for (i in listOf(0, bytes.size / 2, bytes.lastIndex)) {
            val corrupt = bytes.copyOf()
            corrupt[i]++
            assertFalse(receipt.matches(corrupt.inputStream()))
        }
        val longer = (bytes + ByteArray(100)).inputStream()
        assertFalse(receipt.matches(longer))
        assertEquals(99, longer.available())
    }

    @Test fun versionOneRequiresEveryPathSizeAndDigest() {
        val file = "files/home" to "abc"
        val index = "inventory.sha256" to inventory
        val dir = tmp.newFolder()
        DesktopArchive.read(archive(file, index).inputStream(), dir)
        assertEquals("abc", File(dir, "home").readText())
        invalid(archive(file))
        invalid(archive(index))
        invalid(archive("files/home" to "abd", index))
        invalid(archive(file, "files/extra" to "", index))
        invalid(archive(file, index, "files/extra" to ""))
        for (bad in listOf(
            inventory.replace(" 1", " 2"),
            inventory.replace("home", "other"),
            inventory.replace("\t3", "\t4"),
            inventory + "$hash\t3\thome\n",
        )) invalid(archive(file, "inventory.sha256" to bad))
    }

    @Test fun unsafeNamesDuplicatesLinksAndFileDirectoryCollisionsFailEvenWithMatchingChecksums() {
        fun named(vararg names: String, link: String? = null): ByteArray {
            val paths = names.map { "files/$it" to "abc" }
            val index = "OML-DESKTOP 1\n" + names.joinToString("") { "$hash\t3\t$it\n" }
            return archive(*paths.toTypedArray(), "inventory.sha256" to index, link = link)
        }
        for (bad in listOf("../escape", "a/../../escape", "/abs", "C:/bad", "a//b", "a/./b", "dir/", "a\tb", "a/".repeat(16) + "b")) {
            invalid(named(bad))
        }
        assertFalse(File(tmp.root, "escape").exists())
        invalid(named("home", "home"))
        invalid(named("home", "home/other"))
        invalid(named("home/other", "home"))
        invalid(named("home", link = "files/home"))
    }

    @Test fun requiresPrivateEmptyRealDirectoryAndRefusesSourceLinks() {
        val bytes = archive("files/home" to "abc", "inventory.sha256" to inventory)
        val dir = tmp.newFolder()
        val alias = Files.createSymbolicLink(tmp.root.toPath().resolve("alias"), dir.toPath()).toFile()
        rejected { DesktopArchive.read(bytes.inputStream(), alias) }
        rejected { DesktopArchive.read(bytes.inputStream(), File(tmp.root, "missing")) }
        val existing = File(dir, "home").apply { writeText("keep") }
        rejected { DesktopArchive.read(bytes.inputStream(), dir) }
        assertEquals("keep", existing.readText())
        rejected { DesktopArchive.write(alias, ByteArrayOutputStream()) }
        Files.createSymbolicLink(dir.toPath().resolve("nested"), existing.toPath())
        rejected { DesktopArchive.write(dir, ByteArrayOutputStream()) }
    }

    @Test fun damagedZipAndInterruptedInputLeaveNoTemporaryArchive() {
        val bytes = archive("files/home" to "abc", "inventory.sha256" to inventory)
        invalid(bytes.copyOf(bytes.size - 1))
        invalid(bytes.copyOf(bytes.size / 2))
        invalid(bytes + 0.toByte())
        invalid(byteArrayOf())
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("Provider disconnected")
        }
        rejected { DesktopArchive.read(broken, tmp.newFolder()) }
        assertTrue(tmp.root.listFiles()!!.all { it.isDirectory })
    }

    @Test fun centralDirectoryMustAgreeWithStreamedNamesSizesAndChecksums() {
        val bytes = archive("files/home" to "abc", "inventory.sha256" to inventory)
        val start = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(bytes.size - 6)
        for (offset in listOf(16, 20, 24, 46)) {
            val edited = bytes.copyOf()
            edited[start + offset]++
            invalid(edited)
        }
    }

    @Test fun limitsApplyToExpandedBytesInBothDirections() {
        val source = tmp.newFolder()
        RandomAccessFile(File(source, "large"), "rw").use { it.setLength(64L * 1024 * 1024 + 1) }
        assertThrows(DesktopArchive.LimitExceeded::class.java) { DesktopArchive.write(source, ByteArrayOutputStream()) }
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("files/large"))
            val zeros = ByteArray(8192)
            repeat(8193) { zip.write(zeros) }
            zip.putNextEntry(ZipEntry("inventory.sha256"))
        }
        val dir = tmp.newFolder()
        assertThrows(DesktopArchive.LimitExceeded::class.java) { DesktopArchive.read(bytes.toByteArray().inputStream(), dir) }
        assertTrue(File(dir, "large").length() <= 64L * 1024 * 1024)
    }

    @Test fun budgetAllowsExactLimitsAndRejectsNegativeSizesAsMalformed() {
        val total = DesktopArchive.Budget()
        val malformed = assertThrows(IllegalArgumentException::class.java) { total.add(-1) }
        assertFalse(malformed is DesktopArchive.LimitExceeded)
        repeat(8) { total.add(64L * 1024 * 1024) }
        total.add(0)
        assertThrows(DesktopArchive.LimitExceeded::class.java) { total.add(1) }
        val files = DesktopArchive.Budget()
        repeat(4096) { files.add(0) }
        assertThrows(DesktopArchive.LimitExceeded::class.java) { files.add(0) }
    }

    @Test fun tooManyFilesFailBeforeExtraction() {
        val files = Array(4097) { "files/$it" to "abc" }
        val bytes = archive(*files, "inventory.sha256" to inventory)
        val dir = tmp.newFolder()
        assertThrows(DesktopArchive.LimitExceeded::class.java) { DesktopArchive.read(bytes.inputStream(), dir) }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test fun shortDocumentIsInvalidRatherThanAProviderReadFailure() {
        for (size in listOf(0, 8, 21)) {
            assertThrows(IllegalArgumentException::class.java) {
                DesktopArchive.read(ByteArray(size).inputStream(), tmp.newFolder())
            }
        }
    }
}
