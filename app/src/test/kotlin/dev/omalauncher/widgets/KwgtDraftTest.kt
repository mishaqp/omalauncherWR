package dev.omalauncher.widgets

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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

    @Test fun preservesFlowDeclarationsAndVersionThroughArchiveSeedAndNativeEdit() {
        for (format in listOf(13, 17)) {
            val draft = files.newFolder()
            val original = flowPreset(format)
            val source = File(draft, "preset.json").apply { writeText(original.toString()) }
            val archive = File(files.newFolder(), "158-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
            val first = archive.outputStream().use { KwgtDraft.pack(files.root, draft.toPath().fileName, it, archive.name) }
            assertEquals(KwgtDraft.Design("Morning", format, 2, 1, 2), first)
            assertEquals(first, KwgtDraft.archiveDesign(archive))
            val restored = files.newFolder()
            KwgtDraft.seed(archive, restored)
            val seeded = File(restored, "preset.json").readText()
            assertEquals(original.toString(), JSONObject(seeded).toString())
            val native = File(files.newFolder(), "158-60c87462-5406-42f3-8db6-fa8ebd14c953.kwgt")
            assertEquals(first, native.outputStream().use { KwgtDraft.packNative(archive, seeded.toByteArray(), it, native.name) })
            assertTrue(KwgtDraft.sameContent(archive, native))
            assertEquals(first, KwgtDraft.archiveDesign(native))
            assertEquals(original.toString(), source.readText())
        }
    }

    @Test fun rejectsDraftsThatWouldSilentlyLoseFlowsBeforeWritingAnArchive() {
        val draft = files.newFolder()
        for (format in listOf(11, 12)) {
            val bytes = flowPreset(format).toString().toByteArray()
            File(draft, "preset.json").writeBytes(bytes)
            val binary = ByteArrayOutputStream()
            fun verify(block: () -> Unit) {
                val error = runCatching(block).exceptionOrNull()
                assertTrue(error is IOException && error.message.orEmpty().contains("drops Flow declarations below preset format 13"))
                assertEquals(0, binary.size())
            }
            verify { pack(draft, binary) }
            verify { KwgtDraft.packNative(null, bytes, binary, null) }
        }
    }

    @Test fun legacyArchivesCanStillBeReadAndSeededForRecovery() {
        val archive = File(files.root, "158-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        val original = flowPreset(11).toString().toByteArray()
        ZipOutputStream(archive.outputStream()).use { writer ->
            writer.putNextEntry(ZipEntry("preset.json"))
            writer.write(original)
            writer.closeEntry()
        }
        assertEquals(11, KwgtDraft.archiveDesign(archive).format)
        assertEquals(2, KwgtDraft.archiveDesign(archive).flows)
        val restored = files.newFolder()
        KwgtDraft.seed(archive, restored)
        assertArrayEquals(original, File(restored, "preset.json").readBytes())
    }

    @Test fun recognizesSupportedFormatsWithoutAssumingFutureOrFractionalVersions() {
        val draft = files.newFolder()
        val path = File(draft, "preset.json")
        for (format in 11..17) {
            val preset = JSONObject(presetText())
            preset.getJSONObject("preset_info").put("version", format)
            path.writeText(preset.toString())
            val design = KwgtDraft.pack(files.root, draft.toPath().fileName, ByteArrayOutputStream())
            assertEquals(format, design.format)
            assertEquals(0, design.flows)
        }
        for (unsupported in listOf(10, 18, 13.5, 4294967309L, "unexpected")) {
            val preset = JSONObject(presetText())
            preset.getJSONObject("preset_info").put("version", unsupported)
            path.writeText(preset.toString())
            assertTrue(runCatching { pack(draft, ByteArrayOutputStream()) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun preservesABundledVectorThroughPlacementAndBothKindsOfEditing() {
        val draft = files.newFolder()
        val path = "bitmaps/sun.svg"
        val preset = JSONObject(presetText())
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><circle cx="12" cy="12" r="8" fill="#AABBCC"/></svg>""".toByteArray()
        val items = preset.getJSONObject("preset_root").getJSONArray("viewgroup_items")
        items.put(JSONObject().put("internal_type", "BitmapModule").put("bitmap_mode", "VECTOR").put("bitmap_bitmap", "kfile://org.kustom.provider/$path"))
        File(draft, "preset.json").writeText(preset.toString())
        File(draft, path).apply { parentFile!!.mkdir(); writeBytes(svg) }
        val archive = File(files.newFolder(), "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        archive.outputStream().use { pack(draft, it) }
        val seed = files.newFolder()
        KwgtDraft.seed(archive, seed)
        assertArrayEquals(svg, File(seed, path).readBytes())
        val edit = ByteArrayOutputStream()
        KwgtDraft.packNative(archive, File(seed, "preset.json").readBytes(), edit, null)
        val entries = ZipInputStream(edit.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes() }
        }
        assertArrayEquals(svg, entries.getValue(path))
        val editedItems = JSONObject(entries.getValue("preset.json").decodeToString()).getJSONObject("preset_root").getJSONArray("viewgroup_items")
        val vector = editedItems.getJSONObject(editedItems.length() - 1)
        assertEquals("VECTOR", vector.getString("bitmap_mode"))
        assertEquals("kfile://org.kustom.provider/$path", vector.getString("bitmap_bitmap"))
    }

    @Test fun failsClearlyWhenAVectorUsesUnsupportedElements() {
        val draft = files.newFolder()
        File(draft, "preset.json").writeText(presetText())
        File(draft, "bitmaps/sun.svg").apply {
            parentFile!!.mkdir()
            writeText("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><text>sun</text></svg>""")
        }
        val problem = runCatching { pack(draft, ByteArrayOutputStream()) }.exceptionOrNull()
        assertTrue(problem is IOException && problem.message.orEmpty().contains("Unsupported KWGT SVG: sun.svg"))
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

    @Test fun selectsTheLoadedRevisionAndNotAnUnconfirmedArchiveWithTheSameTitle() {
        val draft = files.newFolder()
        val source = File(draft, "preset.json").apply { writeText(presetText()) }
        val directory = files.newFolder()
        val legacy = File(directory, "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        val edit = File(directory, "41-60c87462-5406-42f3-8db6-b5bdb114c953.kwgt")
        val foreign = File(directory, "42-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        legacy.outputStream().use { pack(draft, it) }
        legacy.copyTo(foreign)
        val displayTitle = edit.outputStream().use { KwgtDraft.pack(draft.parentFile!!, File(draft.name).toPath(), it, edit.name).title }
        val stagedTitle = KwgtDraft.archiveTitle(edit)
        assertEquals("Morning", displayTitle)
        assertNotEquals("Morning", stagedTitle)
        assertEquals("Morning", JSONObject(source.readText()).getJSONObject("preset_info").getString("title"))
        val archives = listOf(edit, foreign, legacy)
        assertEquals(legacy, activeKwgtArchive(archives, 41, KwgtWidgetState(true, "Morning")))
        assertEquals(edit, activeKwgtArchive(archives, 41, KwgtWidgetState(true, stagedTitle)))
        assertNull(activeKwgtArchive(archives, 41, KwgtWidgetState(false, stagedTitle)))
        assertNull(activeKwgtArchive(archives, 999, KwgtWidgetState(true, "Morning")))
    }

    @Test fun seedsAnEditWithTheOriginalTitleLayersAndAssets() {
        val draft = files.newFolder()
        val original = JSONObject(presetText()).apply {
            getJSONObject("preset_root").put("internal_events", org.json.JSONArray().put(JSONObject("""{"type":"SINGLE_TAP","action":"LAUNCH_APP","intent":"intent:#Intent;component=example/.Clock;end"}""")))
        }
        File(draft, "preset.json").writeText(original.toString())
        val bytes = byteArrayOf(21, 28, 35)
        File(draft, "bitmaps/texture.png").apply { parentFile!!.mkdir(); writeBytes(bytes) }
        val archive = File(files.newFolder(), "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        archive.outputStream().use { KwgtDraft.pack(draft.parentFile!!, File(draft.name).toPath(), it, archive.name) }
        val restored = files.newFolder()
        KwgtDraft.seed(archive, restored)
        val seeded = JSONObject(File(restored, "preset.json").readText())
        assertEquals("Morning", seeded.getJSONObject("preset_info").getString("title"))
        assertEquals(original.getJSONObject("preset_root").toString(), seeded.getJSONObject("preset_root").toString())
        assertArrayEquals(bytes, File(restored, "bitmaps/texture.png").readBytes())
        ZipFile(archive).use { assertTrue(it.getEntry("preset.json").size > 0) }
    }

    @Test fun detectsAnAlreadyConfirmedDraftDespiteFreshRevisionStamps() {
        val draft = files.newFolder()
        val input = File(draft, "preset.json").apply { writeText(presetText()) }
        val bitmap = File(draft, "bitmaps/sun.png").apply {
            parentFile!!.mkdir()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val dir = files.newFolder()
        val confirmed = File(dir, "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        val retry = File(dir, "41-60c87462-5406-42f3-8db6-b5bdb114c953.kwgt")
        confirmed.outputStream().use { KwgtDraft.pack(draft.parentFile!!, File(draft.name).toPath(), it, confirmed.name) }
        val parsed = JSONObject(input.readText())
        input.writeText(JSONObject().put("preset_root", parsed.getJSONObject("preset_root")).put("preset_info", parsed.getJSONObject("preset_info")).toString(2))
        retry.outputStream().use { KwgtDraft.pack(draft.parentFile!!, File(draft.name).toPath(), it, retry.name) }
        assertTrue(KwgtDraft.sameContent(confirmed, retry))

        bitmap.writeBytes(byteArrayOf(3, 2, 1))
        retry.outputStream().use { KwgtDraft.pack(draft.parentFile!!, File(draft.name).toPath(), it, retry.name) }
        assertFalse(KwgtDraft.sameContent(confirmed, retry))

        bitmap.delete()
        retry.outputStream().use { KwgtDraft.pack(draft.parentFile!!, File(draft.name).toPath(), it, retry.name) }
        assertFalse(KwgtDraft.sameContent(confirmed, retry))
    }

    @Test fun neverAcknowledgesADifferentTitleAsThePreviousRevision() {
        val draft = files.newFolder()
        val input = File(draft, "preset.json").apply { writeText(presetText()) }
        val dir = files.newFolder()
        val original = File(dir, "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        val renamed = File(dir, "41-60c87462-5406-42f3-8db6-b5bdb114c953.kwgt")
        original.outputStream().use { pack(draft, it) }
        input.writeText(presetText().replace("Morning", "Evening"))
        renamed.outputStream().use { KwgtDraft.pack(draft.parentFile!!, File(draft.name).toPath(), it, renamed.name) }
        assertFalse(KwgtDraft.sameContent(original, renamed))
    }

    @Test fun confirmsTheSameFreePlacementAfterTheFirstReplyWasLost() = runBlocking {
        val frame = requireNotNull(FaceFrame.parse(listOf("80%", "88dp", "center", "bottom-16dp")))
        val original = KwgtPlacedFrame(2, frame)
        val draft = files.newFolder()
        val input = File(draft, "preset.json").apply { writeText(presetText()) }
        val archives = files.newFolder()
        val placed = File(archives, "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        val submitted = File(archives, "41-60c87462-5406-42f3-8db6-b5bdb114c953.kwgt")
        placed.outputStream().use { pack(draft, it) }
        submitted.outputStream().use { pack(draft, it) }
        val confirm = { KwgtDraft.sameContent(placed, submitted) }

        assertTrue(confirmsKwgtFreeReplay(original, frame, { original }) { confirm() })

        input.writeText(presetText().replace("Morning", "Evening"))
        submitted.outputStream().use { pack(draft, it) }
        assertFalse(confirmsKwgtFreeReplay(original, frame, { original }) { confirm() })
    }

    @Test fun doesNotAcceptAFreePlacementThatWasNotCreatedHereOrHasMoved() = runBlocking {
        val frame = requireNotNull(FaceFrame.parse(listOf("80%", "88dp", "center", "bottom-16dp")))
        val otherFrame = requireNotNull(FaceFrame.parse(listOf("80%", "88dp", "center", "0dp")))
        val original = KwgtPlacedFrame(2, frame)
        val moved = original.copy(page = 3)
        assertFalse(confirmsKwgtFreeReplay(null, frame, { original }) { error("not a replay") })
        assertFalse(confirmsKwgtFreeReplay(original, otherFrame, { original }) { error("requested frame changed") })
        assertFalse(confirmsKwgtFreeReplay(original, frame, { moved }) { error("placement already moved") })
        var current = original
        assertFalse(confirmsKwgtFreeReplay(original, frame, { current }) {
            current = moved
            true
        })
    }

    @Test fun evictsOnlyExpiredEditSeedsAndRetainsTheRunningDraft() {
        val sessions = KwgtDraftSessions<File> { it }
        val seeds = (1..25).associateWith { index -> files.newFolder().also { File(it, "preset.json").writeText(presetText()) } }
        for ((index, seed) in seeds) sessions.remember(index.toString(), seed, running = "1")
        assertEquals(seeds.getValue(1), sessions["1"])
        assertNull(sessions["2"])
        assertFalse(seeds.getValue(2).exists())
        for (index in (3..25) + 1) assertTrue(seeds.getValue(index).isDirectory)
    }

    @Test fun createsTheKustomSingleTapShapeWithTheExactSelectedIntent() {
        val intent = "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;component=example/.Clock;end"
        val json = kwgtLaunchTap(intent)
        assertEquals("SINGLE_TAP", json.getString("type"))
        assertEquals("LAUNCH_APP", json.getString("action"))
        assertEquals(intent, json.getString("intent"))
    }

    @Test fun keepsAFetchedRevisionPendingAcrossSessionsUntilKwgtConfirmsThatExactRevision() {
        val dir = files.newFolder()
        val previous = File(dir, "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt").apply { writeText("previous") }
        val next = File(dir, "41-60c87462-5406-42f3-8db6-b5bdb114c953.kwgt").apply { writeText("next") }
        val revisions = KwgtRevisions(dir)
        revisions.stage(previous, next, "New title")
        assertEquals("next", revisions.read(next.name, open = File::readText))
        val restarted = KwgtRevisions(dir)
        assertFalse(restarted.reconcile(41, KwgtWidgetState(true, "Previous title"), retireUnfetched = true))
        assertTrue(previous.exists() && next.exists())
        assertTrue(restarted.reconcile(41, KwgtWidgetState(true, "New title"), retireUnfetched = true))
        assertFalse(previous.exists())
        assertTrue(next.exists())
    }

    @Test fun retiresAnUnfetchedRevisionBeforeAnotherRequestCanReadIt() {
        val dir = files.newFolder()
        val previous = File(dir, "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt").apply { writeText("previous") }
        val next = File(dir, "41-60c87462-5406-42f3-8db6-b5bdb114c953.kwgt").apply { writeText("next") }
        val revisions = KwgtRevisions(dir)
        revisions.stage(previous, next, "Not loaded")
        assertTrue(revisions.reconcile(41, null, retireUnfetched = true))
        assertNull(revisions.read(next.name, open = File::readText))
        assertTrue(previous.exists())
    }

    @Test fun aRebootCanRecoverAFetchedRevisionOnlyAfterKwgtRestoresThePreviousPreset() {
        val source = files.newFolder()
        File(source, "preset.json").writeText(presetText())
        val dir = files.newFolder()
        val previous = File(dir, "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        previous.outputStream().use { pack(source, it) }
        val next = File(dir, "41-60c87462-5406-42f3-8db6-b5bdb114c953.kwgt").apply { writeText("next") }
        val revisions = KwgtRevisions(dir)
        revisions.stage(previous, next, "New title", bootCount = 8)
        revisions.read(next.name, open = File::readText)
        val oldTitle = KwgtWidgetState(true, "Morning")
        assertFalse(revisions.reconcile(41, oldTitle, retireUnfetched = true, bootCount = 8))
        assertFalse(revisions.reconcile(41, null, retireUnfetched = true, bootCount = 9))
        assertTrue(revisions.reconcile(41, oldTitle, retireUnfetched = true, bootCount = 9))
        assertFalse(next.exists())
        assertTrue(previous.exists())
    }

    @Test fun aFailedOpenDoesNotMarkTheRevisionAsFetched() {
        val dir = files.newFolder()
        val previous = File(dir, "41-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt").apply { writeText("previous") }
        val next = File(dir, "41-60c87462-5406-42f3-8db6-b5bdb114c953.kwgt").apply { writeText("next") }
        val revisions = KwgtRevisions(dir)
        revisions.stage(previous, next, "New title")
        assertTrue(runCatching { revisions.read(next.name) { throw IOException("unable to open") } }.isFailure)
        assertTrue(revisions.reconcile(41, null, retireUnfetched = true))
        assertFalse(next.exists())
    }

    @Test fun findsAnExactCellWithoutShrinkingOrMovingOthers() {
        val existing = listOf(Cell(0, 0, 2, 1), Cell(3, 0, 2, 3))
        assertEquals(Cell(0, 1, 3, 2), kwgtFreeCell(5, 3, 3, 2, existing))
        assertEquals(null, kwgtFreeCell(5, 3, 4, 2, existing))
        assertEquals(null, kwgtFreeCell(5, 3, 2, 4, existing))
        assertEquals(null, kwgtFreeCell(5, 3, 0, 1, existing))
    }

    @Test fun exactAgentCoordinatesDoNotFallBackToAnotherSpotOrOverflowTheGrid() {
        val occupied = listOf(Cell(0, 0, 2, 2))
        assertEquals(Cell(3, 2, 2, 2), kwgtFreeCell(5, 4, 2, 2, occupied, origin = 3 to 2))
        assertNull(kwgtFreeCell(5, 4, 2, 2, occupied, origin = 1 to 1))
        assertNull(kwgtFreeCell(5, 4, 2, 2, occupied, origin = 4 to 2))
        assertNull(kwgtFreeCell(5, 4, 1, 1, occupied, origin = Int.MAX_VALUE to 0))
        assertNull(kwgtFreeCell(5, 4, 1, 1, occupied, origin = 1 to -1))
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

    private fun pack(draft: File, out: OutputStream) = KwgtDraft.pack(draft.parentFile!!, File(draft.name).toPath(), out).title

    private fun flowPreset(format: Int): JSONObject {
        val preset = JSONObject(presetText())
        preset.getJSONObject("preset_info").put("version", format)
        val root = preset.getJSONObject("preset_root")
        root.put("internal_flows", org.json.JSONArray("""[{"id":"root-flow","name":"Local event","triggers":[],"actions":[]}]"""))
        root.getJSONArray("viewgroup_items").put(JSONObject("""{
            "internal_type":"OverlapLayerModule",
            "internal_events":[{"type":"SINGLE_TAP","action":"FLOW","flow":"nested-flow"}],
            "internal_flows":[{"id":"nested-flow","name":"Remember event","triggers":[],"actions":[]}],
            "viewgroup_items":[]
        }"""))
        return preset
    }

    private fun presetText() = JSONObject()
        .put("preset_info", JSONObject().put("title", "Morning").put("version", 11).put("width", 360).put("height", 180).put("locked", false))
        .put("preset_root", JSONObject("""{"internal_type":"RootLayerModule","viewgroup_items":[{"internal_type":"TextModule","text_expression":"${'$'}df(HH:mm)${'$'}"}]}"""))
        .toString()
}
