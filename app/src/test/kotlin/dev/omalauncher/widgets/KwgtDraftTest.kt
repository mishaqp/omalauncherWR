package dev.omalauncher.widgets

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream

class KwgtDraftTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun packsALivePresetWithItsOwnImages() {
        val draft = files.newFolder()
        val preset = File(draft, "preset.json").apply { writeText(presetText()) }
        val bitmap = File(draft, "bitmaps/sun.png").apply {
            parentFile!!.mkdir()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val packed = ByteArrayOutputStream()
        assertEquals("Morning", pack(draft, packed))
        val entries = ZipInputStream(packed.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes() }
        }
        assertEquals(setOf("preset.json", "bitmaps/sun.png"), entries.keys)
        assertArrayEquals(preset.readBytes(), entries.getValue("preset.json"))
        assertArrayEquals(bitmap.readBytes(), entries.getValue("bitmaps/sun.png"))
    }

    @Test fun doesNotPackageLinksOrUnrelatedFiles() {
        val draft = files.newFolder()
        File(draft, "preset.json").writeText(presetText())
        File(draft, "notes.txt").writeText("draft notes")
        val packed = ByteArrayOutputStream()
        pack(draft, packed)
        val entries = ZipInputStream(packed.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name }.toList()
        }
        assertEquals(listOf("preset.json"), entries)
        val elsewhere = files.newFile()
        File(draft, "fonts").mkdir()
        Files.createSymbolicLink(File(draft, "fonts/sneaky.ttf").toPath(), elsewhere.toPath())
        assertTrue(runCatching { pack(draft, ByteArrayOutputStream()) }.exceptionOrNull() is IOException)
    }

    @Test fun rejectsLockedEmptyAndUnrecognizedPresets() {
        val draft = files.newFolder()
        val preset = File(draft, "preset.json")
        for (invalid in listOf("{}", "[]", presetText().replace("false", "true"), presetText().replace("RootLayerModule", "Unknown"))) {
            preset.writeText(invalid)
            assertTrue(runCatching { pack(draft, ByteArrayOutputStream()) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun acceptsOnlyTheConfiguredExpectedTitle() {
        assertFalse(KwgtWidgetState(false, "Morning").matches("Morning"))
        assertFalse(KwgtWidgetState(true, "Evening").matches("Morning"))
        assertTrue(KwgtWidgetState(true, "Morning").matches("Morning"))
    }

    @Test fun findsAnExactCellWithoutShrinkingOrMovingOthers() {
        val existing = listOf(Cell(0, 0, 2, 1), Cell(3, 0, 2, 3))
        assertEquals(Cell(0, 1, 3, 2), kwgtFreeCell(5, 3, 3, 2, existing))
        assertEquals(null, kwgtFreeCell(5, 3, 4, 2, existing))
        assertEquals(null, kwgtFreeCell(5, 3, 2, 4, existing))
        assertEquals(null, kwgtFreeCell(5, 3, 0, 1, existing))
    }

    @Test fun packagesTheActualShippedTemplate() {
        val draft = files.newFolder()
        val example = File("src/main/assets/kwgt/preset-example.json")
        example.copyTo(File(draft, "preset.json"))
        val packed = ByteArrayOutputStream()
        assertEquals("Dawn gauge", pack(draft, packed))
        ZipInputStream(packed.toByteArray().inputStream()).use {
            assertEquals("preset.json", it.nextEntry.name)
            assertArrayEquals(example.readBytes(), it.readBytes())
        }
        assertTrue(example.readText().contains("${'$'}df(HH:mm)${'$'}"))
        assertTrue(example.readText().contains("${'$'}bi(level)${'$'}"))
    }

    @Test fun recognizesKustomArchiveAndEntryRequestsAndRejectsOtherPaths() {
        val name = "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt"
        assertEquals(41, kwgtArchiveOwner(name))
        assertEquals(null, kwgtArchiveOwner("2147483648-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt"))
        assertEquals(name, kwgtArchiveName(listOf("widgets", name)))
        assertEquals(name, kwgtArchiveName(listOf("widgets", name, "preset.json")))
        assertEquals(name, kwgtArchiveName(listOf("widgets", name, "bitmaps", "stripe.png")))
        assertEquals(null, kwgtArchiveName(listOf("widgets", "arbitrary.kwgt")))
        assertEquals(null, kwgtArchiveName(listOf("other", name)))
        assertEquals(null, kwgtArchiveName(listOf("widgets", name, "bitmaps", "../outside.png")))
        assertEquals(null, kwgtArchiveName(listOf("widgets", name, "private.json")))
    }

    @Test fun boundsMemoryForOversizedDrafts() {
        val draft = files.newFolder()
        File(draft, "preset.json").writeText(presetText())
        val dir = File(draft, "bitmaps").also { it.mkdir() }
        val oversize = File(dir, "wallpaper.png")
        oversize.outputStream().use { it.channel.position(8L * 1024 * 1024).write(java.nio.ByteBuffer.wrap(byteArrayOf(1))) }
        val error = runCatching { pack(draft, ByteArrayOutputStream()) }.exceptionOrNull()
        assertEquals("wallpaper.png exceeds the KWGT preset size limit", error?.message)
    }

    @Test fun refusesALinkInAnAncestorDirectory() {
        val trusted = files.newFolder()
        val outside = files.newFolder()
        File(outside, "draft").mkdir()
        File(outside, "draft/preset.json").writeText(presetText())
        Files.createSymbolicLink(File(trusted, "kwgt").toPath(), outside.toPath())
        val out = ByteArrayOutputStream()
        val error = runCatching { KwgtDraft.pack(trusted, File("kwgt/draft").toPath(), out) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(0, out.size())
    }

    private fun pack(draft: File, out: OutputStream) = KwgtDraft.pack(draft.parentFile!!, File(draft.name).toPath(), out)

    private fun presetText() = JSONObject()
        .put("preset_info", JSONObject().put("title", "Morning").put("version", 11).put("width", 360).put("height", 180).put("locked", false))
        .put("preset_root", JSONObject("""{"internal_type":"RootLayerModule","viewgroup_items":[{"internal_type":"TextModule","text_expression":"${'$'}df(HH:mm)${'$'}"}]}"""))
        .toString()
}
