package dev.omalauncher.widgets

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KwgtPreviewTest {
    @get:Rule val folder = TemporaryFolder()

    private fun png(width: Int = 1, height: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = DataOutputStream(out)
        writer.writeLong(-0x76afb1b8f2f5e5f6L)
        fun chunk(type: String, data: ByteArray) {
            val tag = type.toByteArray(Charsets.US_ASCII)
            val crc = CRC32().apply { update(tag); update(data) }
            writer.writeInt(data.size)
            writer.write(tag)
            writer.write(data)
            writer.writeInt(crc.value.toInt())
        }
        val header = ByteArrayOutputStream()
        DataOutputStream(header).use { it.writeInt(width); it.writeInt(height); it.write(byteArrayOf(8, 6, 0, 0, 0)) }
        chunk("IHDR", header.toByteArray())
        val data = ByteArrayOutputStream()
        DeflaterOutputStream(data).use { it.write(byteArrayOf(0, 0, 0, 0, 0)) }
        chunk("IDAT", data.toByteArray())
        chunk("IEND", byteArrayOf())
        return out.toByteArray()
    }

    private fun read(bytes: ByteArray, length: Long = bytes.size.toLong()) = readKwgtPreview(bytes.inputStream(), length)
    private fun rejected(reason: String, op: () -> Unit) =
        assertEquals(reason, assertThrows(KwgtPreviewProblem::class.java, op).status)

    @Test fun requiresCompleteCrcCheckedBoundedPngBeforePublication() {
        val bytes = png()
        val image = read(bytes)
        assertArrayEquals(bytes, image.bytes)
        assertEquals(1, image.width)
        assertEquals(1, image.height)
        rejected("invalid_png") { read(bytes.copyOf(bytes.size - 1)) }
        rejected("invalid_png") { read(bytes + 0.toByte()) }
        rejected("invalid_png") { read(bytes.clone().apply { this[42] = (this[42].toInt() xor 4).toByte() }) }
        rejected("invalid_dimensions") { read(png(4000, 4000)) }
        rejected("unsupported_stream") { read(bytes, -1) }
        rejected("too_large") { read(bytes, 2 * 1024 * 1024 + 1L) }
        rejected("changed_while_reading") { read(bytes, bytes.size - 1L) }
    }

    @Test fun freshAndEditedPresetsNeedTheirOwnMarkerButRetryComparesEditableContent() {
        val label = "Погода"
        val bytes = """{"preset_info":{"title":"$label","width":120,"height":120,"version":11,"pflags":0},"preset_root":{"internal_type":"RootLayerModule","viewgroup_items":[{"internal_type":"TextModule","text_expression":"hello"}]}}""".toByteArray()
        fun archive(id: Int, stamped: Boolean = true): File {
            val file = File(folder.root, "$id-${java.util.UUID.randomUUID()}.kwgt")
            val title = file.outputStream().use { KwgtDraft.packNative(null, bytes, it, if (stamped) file.name else null).title }
            assertEquals(label, title)
            return file
        }
        val fresh = archive(41)
        val repeated = archive(41)
        val legacy = archive(41, stamped = false)
        val unrelated = archive(42)
        val files = listOf(fresh, repeated, legacy, unrelated)
        val a = KwgtWidgetState(true, KwgtDraft.revisionTitle(label, fresh.name))
        val b = KwgtWidgetState(true, KwgtDraft.revisionTitle(label, repeated.name))
        assertEquals(KwgtPreviewPreset(fresh, label, a.title!!), confirmedPreviewPreset(41, a, files))
        assertEquals(repeated, confirmedPreviewPreset(41, b, files)?.archive)
        assertNull(confirmedPreviewPreset(42, a, files))
        assertNull(confirmedPreviewPreset(41, KwgtWidgetState(true, label), files))
        assertNull(confirmedPreviewPreset(41, KwgtWidgetState(false, a.title), files))
        assertTrue(KwgtDraft.sameContent(fresh, repeated))
        assertTrue(KwgtDraft.sameContent(legacy, repeated))
    }

    @Test fun reclaimsThePreviousImageAndKeepsTheNewFileWhenDiscardingAnOldReceipt() {
        val privateDir = folder.newFolder("private")
        val dir = folder.newFolder("xdg")
        val files = KwgtPreviewFiles(privateDir, dir)
        val image = read(png())
        val first = files.publish(12, image)
        assertArrayEquals(image.bytes, first.readBytes())
        val second = files.publish(12, image)
        assertNotEquals(first.name, second.name)
        assertFalse(first.exists())
        files.discard(first)
        assertEquals(listOf(second), dir.listFiles()?.toList())
        files.discard(second)
        assertTrue(dir.listFiles().isNullOrEmpty())
        assertTrue(privateDir.listFiles().isNullOrEmpty())
    }

    @Test fun doesNotFollowAGuestFileOrDirectorySymlinkDuringCleanupOrPublication() {
        val privateDir = folder.newFolder("private")
        val dir = folder.newFolder("xdg")
        val files = KwgtPreviewFiles(privateDir, dir)
        val image = read(png())
        val first = files.publish(2, image)
        val outside = File(privateDir, "unrelated").apply { writeText("keep") }
        Files.delete(first.toPath())
        Files.createSymbolicLink(first.toPath(), outside.toPath())
        files.publish(3, image)
        assertEquals("keep", outside.readText())
        val link = File(folder.root, "xdg-link")
        Files.createSymbolicLink(link.toPath(), dir.toPath())
        rejected("guest_unavailable") { KwgtPreviewFiles(privateDir, link).publish(2, image) }
    }
}
