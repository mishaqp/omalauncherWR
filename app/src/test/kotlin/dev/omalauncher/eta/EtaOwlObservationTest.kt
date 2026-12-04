package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.sha256Hex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.Base64

class EtaOwlObservationTest {
    @get:Rule val folder = TemporaryFolder()
    private val name = "Мой виджет.owl"
    private val body = "face \"Hello\" { Text { text: \"Hi\" } }"
    private val sha = sha256Hex(body.toByteArray())
    private val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Y9l5bIAAAAASUVORK5CYII=")
    private fun save() = File(folder.root, name).apply { writeText(body) }
    private fun receipt(text: String) = File(File(folder.root, ".check").apply { mkdir() }, "$name.txt").apply { writeText(text) }
    private fun picture() = File(File(folder.root, ".preview").apply { mkdir() }, "$name.png").apply { writeBytes(png) }
    private fun observe() = etaObserveOwl(folder.root, name, sha)

    @Test fun compilationAndImageEvidenceMustMatchThePublishedSource() {
        save()
        val actual = picture()
        receipt("sha256 $sha\nresult ok\npreview $sha 4x2 1x1\n")
        val verified = observe()
        assertEquals(sha, verified.diskSha)
        assertEquals("loaded", verified.launcher)
        assertEquals("available", verified.preview)
        assertEquals(1 to 1, verified.pixels)
        assertEquals(actual.name, verified.previewName)
        File(folder.root, name).appendText(" ")
        val changed = observe()
        assertNotEquals(sha, changed.diskSha)
        assertEquals("not_current", changed.launcher)
        assertNull(changed.previewName)
    }

    @Test fun aStaleReceiptMissingPictureOrOtherRevisionDoesNotVerifyAPreview() {
        save()
        receipt("sha256 ${"0".repeat(64)}\nresult ok\npreview $sha 4x2 1x1\n")
        assertEquals("pending", observe().launcher)
        receipt("sha256 $sha\nresult ok\npreview ${"0".repeat(64)} 4x2 1x1\n")
        assertEquals("pending", observe().preview)
        receipt("sha256 $sha\nresult ok\npreview $sha 4x2 1x1\n")
        assertNull(observe().previewName)
        picture()
        receipt("sha256 $sha\nresult ok\npreview $sha 4x2 8x8\n")
        assertNull(observe().previewName)
    }

    @Test fun skippedAndFailedAreDistinctAndLinkedArtifactsAreNeverOffered() {
        save()
        receipt("sha256 $sha\nresult ok\npreview-skipped $sha Terminal tiles aren't previewed\n")
        assertEquals("skipped", observe().preview)
        assertEquals("Terminal tiles aren't previewed", observe().reason)
        receipt("sha256 $sha\nresult error\n")
        assertEquals("error", observe().launcher)
        receipt("sha256 $sha\nresult ok\npreview $sha 4x2 1x1\n")
        val link = picture()
        val outside = File(folder.root, "actual.png").apply { writeBytes(png) }
        assertTrue(link.delete())
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertNull(observe().previewName)
    }

    @Test fun unrelatedPathsMissingAndOversizedReceiptsProduceNoEvidence() {
        assertNull(observe().diskSha)
        assertThrows(IllegalArgumentException::class.java) { etaObserveOwl(folder.root, "../wrong.owl", sha) }
        assertThrows(IllegalArgumentException::class.java) { etaObserveOwl(folder.root, name, "x") }
        save()
        picture()
        receipt("sha256 $sha\nresult ok\npreview $sha 4x2 1x1\n" + " ".repeat(8192))
        assertEquals("pending", observe().launcher)
    }
}
