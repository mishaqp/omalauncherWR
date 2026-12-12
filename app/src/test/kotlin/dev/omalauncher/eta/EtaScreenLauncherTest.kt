package dev.omalauncher.eta

import dev.omalauncher.widgets.market.Share
import dev.omalauncher.widgets.market.Shared
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaScreenLauncherTest {
    @get:Rule val folder = TemporaryFolder()
    private val source = """face "TOJI" { meta { owl: 30 }
        Image { src: "/root/file.png" }
    }"""
    private val version = EtaScreenVersion("toji.owl", "TOJI", source, 1, etaRecoverySha256(source.toByteArray()))
    private val report = "sha256 ${version.sha}\nresult ok\npreview ${version.sha} 4x8 1220x2712\n"

    private fun files(): Pair<File, File> {
        val image = folder.newFolder(".preview").resolve("toji.owl.png")
        val bytes = ByteBuffer.allocate(33).putLong(0x89504e470d0a1a0aUL.toLong()).putInt(13).putInt(0x49484452)
            .putInt(1220).putInt(2712).array()
        image.writeBytes(bytes)
        val check = folder.newFolder(".check").resolve("toji.owl.txt").apply { writeText(report) }
        return image to check
    }

    @Test fun requiresBothHashesSuccessAndExactPreviewDimensions() {
        val (image, check) = files()
        assertArrayEquals(image.readBytes(), etaSavedScreenPng(folder.root, version))
        for (invalid in listOf(report.replaceFirst(version.sha, "bad"), report.replace("preview ${version.sha}", "preview bad"),
            report.replace("result ok", "result error"), report.replace("preview ", "preview-skipped "),
            report.replace("1220", "1221"))) {
            check.writeText(invalid)
            assertThrows(IllegalArgumentException::class.java) { etaSavedScreenPng(folder.root, version) }
        }
        check.writeText(report)
        assertThrows(IllegalArgumentException::class.java) { etaSavedScreenPng(folder.root, version.copy(source = "other")) }
        image.writeText("a fake preview")
        assertThrows(IllegalArgumentException::class.java) { etaSavedScreenPng(folder.root, version) }
    }

    @Test fun aPendingRefreshHidesEvenAMatchingGalleryImage() {
        val (image, check) = files()
        val request = File(check.parentFile, "${version.name}.want").apply { writeText(version.sha) }
        assertThrows(IllegalArgumentException::class.java) { etaSavedScreenPng(folder.root, version) }
        assertTrue(request.delete())
        assertArrayEquals(image.readBytes(), etaSavedScreenPng(folder.root, version))
    }

    @Test fun theBundledPhotoFaceKeepsItsPickerThroughReviewWithoutGrantingTheSandboxPhotoAccess() {
        val source = File("src/main/assets/widgets/examples/photo-panels.owl").readText()
        val face = version.copy(source = source, sha = etaRecoverySha256(source.toByteArray()))
        assertTrue(etaScreenNeedsLauncher(face))
        assertThrows(IllegalArgumentException::class.java) { etaCompileWidgetDraft(source) }
        val reviewed = Shared(Share.decode(etaScreenReviewLink(folder.root, face)))
        assertTrue(reviewed.program!!.commands.contains("show photos you pick on Android"))
        assertTrue(reviewed.text.contains("pickImage()"))
        assertTrue(folder.root.listFiles().orEmpty().isEmpty())
    }

    @Test fun rejectsLinkedDirectoriesAndFiles() {
        val (image, check) = files()
        val alternate = File(folder.root, "actual")
        Files.move(image.toPath(), alternate.toPath())
        Files.createSymbolicLink(image.toPath(), alternate.toPath())
        assertThrows(IllegalArgumentException::class.java) { etaSavedScreenPng(folder.root, version) }
        Files.delete(image.toPath())
        Files.move(alternate.toPath(), image.toPath())
        Files.move(check.toPath().parent, alternate.toPath())
        Files.createSymbolicLink(check.toPath().parent, alternate.toPath())
        assertThrows(IllegalArgumentException::class.java) { etaSavedScreenPng(folder.root, version) }
    }

    @Test fun localReviewUsesUniqueSharedNamesWithoutInstallingOrUploading() {
        val existing = File(folder.root, version.name).apply { writeText(source) }
        val link = etaScreenReviewLink(folder.root, version)
        assertNull(Share.pasteId(link))
        val shared = Shared(Share.decode(link))
        assertTrue(shared.program!!.isFace)
        assertTrue(shared.text.contains("/root/file.png"))
        assertTrue(shared.fileName.startsWith("shared-oml-"))
        assertNotEquals(shared.fileName, Shared(Share.decode(etaScreenReviewLink(folder.root, version))).fileName)
        assertEquals(source, existing.readText())
        assertEquals(1, folder.root.listFiles()!!.size)
        assertThrows(IllegalArgumentException::class.java) { etaCompileWidgetDraft(shared.text) }
        val safe = source.replace("""Image { src: "/root/file.png" }""", """Text { text: "Hello" }""")
        val visual = version.copy(source = safe, sha = etaRecoverySha256(safe.toByteArray()))
        assertThrows(IllegalArgumentException::class.java) { etaScreenReviewLink(folder.root, visual) }
    }
}
