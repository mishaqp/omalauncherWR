package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONObject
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

    @Test fun refreshingTheSameRevisionHidesAnOldPreviewUntilTheLauncherReplacesItsReceipt() {
        save()
        picture()
        val report = "sha256 $sha\nresult ok\n"
        val preview = "preview $sha 4x2 1x1\nhome $sha 0 0 4 2 6 12\n"
        val check = receipt(report + preview)
        val request = File(check.parentFile, "$name.want").apply { writeText(sha) }
        assertEquals("pending", observe().preview)
        assertNull(observe().previewName)
        check.writeText(report)
        assertTrue(request.delete())
        assertEquals("pending", observe().preview)
        check.writeText(report + preview)
        assertEquals("available", observe().preview)
    }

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

    @Test fun compilerFailureShowsTheCurrentDiagnosticForTheMatchingRevision() {
        val broken = "widget \"Broken\" { Text : }"
        val file = File(folder.root, name).apply { writeText(broken) }
        val brokenSha = sha256Hex(broken.toByteArray())
        File(File(folder.root, ".errors").apply { mkdir() }, "$name.txt").writeText("outdated error")
        receipt("sha256 $brokenSha\nresult error\n")
        val failed = etaObserveOwl(folder.root, name, brokenSha)
        assertEquals("error", failed.launcher)
        assertTrue(failed.reason.orEmpty().contains("Text"))
        assertFalse(failed.reason.orEmpty().contains("outdated"))
        file.writeText(body)
        val changed = etaObserveOwl(folder.root, name, brokenSha)
        assertEquals("not_current", changed.launcher)
        assertNull(changed.reason)
    }

    @Test fun openingDiagnosisKeepsTheRequestSeparateFromFreshCompilerEvidence() {
        val request = "Explain without editing."
        val broken = "widget \"Broken\" { Text : }"
        val file = File(folder.root, name).apply { writeText(broken) }
        File(File(folder.root, ".errors").apply { mkdir() }, "$name.txt").writeText("outdated error")
        val draft = etaWidgetDiagnosticDraft(folder.root, name, request)
        assertEquals(request, draft.text)
        val diagnostic = JSONObject((draft.attachments.single() as EtaAttachment.Text).content)
        assertEquals(name, diagnostic.getString("file"))
        assertEquals("error", diagnostic.getString("status"))
        assertTrue(diagnostic.getString("error").contains("Text"))
        assertFalse(diagnostic.getString("error").contains("outdated"))
        file.writeText("""widget "Fixed" { Text { text: "Hi" } }""")
        val refreshed = JSONObject((etaWidgetDiagnosticDraft(folder.root, name, request).attachments.single() as EtaAttachment.Text).content)
        assertEquals(refreshed.optString("error"), "compiled", refreshed.getString("status"))
        assertFalse(refreshed.has("error"))
    }

    @Test fun openingWidgetMenuAttachesOnlyTheSelectedWidgetsCurrentCompilerError() {
        val healthy = """widget "Healthy" { Text { text: "Hi" } }"""
        val source = File(folder.root, name).apply { writeText(healthy) }
        val stale = File(File(folder.root, ".errors").apply { mkdir() }, "$name.txt")
        stale.writeText("outdated error")
        File(folder.root, "other.owl").writeText("widget \"Other\" { OtherBroken : }")
        assertEquals(EtaDraft(), etaWidgetDiagnosticDraft(folder.root, name))

        val broken = "widget \"Broken\" { Text : }"
        source.writeText(broken)
        val draft = etaWidgetDiagnosticDraft(folder.root, name)
        assertEquals("", draft.text)
        val attachment = draft.attachments.single() as EtaAttachment.Text
        assertEquals("owl-diagnostic.txt", attachment.name)
        val diagnostic = JSONObject(attachment.content)
        assertEquals(name, diagnostic.getString("file"))
        assertEquals(sha256Hex(broken.toByteArray()), diagnostic.getString("sha256"))
        assertEquals("error", diagnostic.getString("status"))
        val error = diagnostic.getString("error")
        assertTrue(error.contains("Text"))
        assertFalse(error.contains("outdated"))
        assertFalse(error.contains("OtherBroken"))

        source.writeText(healthy)
        assertEquals(EtaDraft(), etaWidgetDiagnosticDraft(folder.root, name))
        assertEquals(EtaDraft(), etaWidgetDiagnosticDraft(folder.root, "missing.owl"))
        assertEquals(EtaDraft(), etaWidgetDiagnosticDraft(folder.root, "../other.owl"))
    }
}
