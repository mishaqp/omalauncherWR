package dev.omalauncher.eta

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class EtaAttachmentLoaderTest {
    private val png = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
    private val jpeg = byteArrayOf(255.toByte(), 216.toByte(), 255.toByte(), 225.toByte())

    private fun rejected(reason: EtaAttachmentFailure = EtaAttachmentFailure.Unsupported, action: () -> Unit) {
        val error = assertThrows(EtaAttachmentLoadException::class.java, action)
        assertEquals(reason, error.reason)
    }

    @Test fun rasterDeclarationsMustAgreeAndArchivesCannotBeClaimedAsText() {
        assertTrue(etaRasterAttachment("image/png", "image.PNG", png))
        assertTrue(etaRasterAttachment("application/octet-stream", "photo.jpeg", jpeg))
        assertTrue(etaRasterAttachment(null, "Photo", "RIFFxxxxWEBP".toByteArray()))
        assertFalse(etaRasterAttachment("application/ld+json", "data.json", "{}".toByteArray()))
        assertFalse(etaRasterAttachment("application/octet-stream", "colors.kt", "fun ".toByteArray()))
        assertFalse(etaRasterAttachment(null, "Makefile", "build:".toByteArray()))
        rejected { etaRasterAttachment("image/jpeg", "a.jpg", png) }
        rejected { etaRasterAttachment("image/png", "a.txt", png) }
        rejected { etaRasterAttachment("text/plain", "notes.txt", jpeg) }
        rejected { etaRasterAttachment("application/x-python-code", "module.pyc", "look".toByteArray()) }
        rejected { etaRasterAttachment("application/zip", "notes.txt", "look".toByteArray()) }
        rejected { etaRasterAttachment("text/plain", "notes.apk", "look".toByteArray()) }
        rejected { etaRasterAttachment("text/plain", "doc.txt", "%PDF-1.6".toByteArray()) }
        rejected { etaRasterAttachment("application/octet-stream", "source", "maybe text".toByteArray()) }
    }

    @Test fun textIsStrictUtf8WithReadableContentAndNamesRevealNoPath() {
        val value = "{\n\t\"город\": \"Казань ☀\"\r\n}\n"
        assertEquals(value, etaAttachmentText(("\uFEFF" + value).toByteArray()))
        rejected { etaAttachmentText(byteArrayOf(0xc3.toByte(), 0x28)) }
        rejected { etaAttachmentText("abc\u0000def".toByteArray()) }
        rejected { etaAttachmentText(byteArrayOf(32, 13, 10)) }
        rejected(EtaAttachmentFailure.TooLarge) { etaAttachmentText(ByteArray(65537) { 0x41 }) }
        assertEquals("pic.jpg", etaAttachmentName("unsafe/middle\\pi\u202ec.PNG", true))
        assertEquals("attachment.txt", etaAttachmentName(null, false))
        val name = etaAttachmentName("🌙".repeat(90) + ".kt", false)
        assertTrue(name.length <= 96)
        assertTrue(name.endsWith(".kt"))
        assertTrue(Charsets.UTF_8.newEncoder().canEncode(name))
    }

    @Test fun truncationCannotLeaveAnUnstableFilenameBeforeTheExtension() {
        val stem = "a".repeat(89)
        for (image in listOf(false, true)) {
            val name = etaAttachmentName("$stem. .more.txt", image)
            assertEquals(stem + if (image) ".jpg" else ".txt", name)
            assertEquals(name, etaAttachmentName(name, image))
        }
    }

    @Test fun namesRemoveUnpairedSurrogatesAndSupplementaryDirectionMarkers() {
        val tag = String(Character.toChars(0xe0001))
        assertEquals("abcd.txt", etaAttachmentName("ab" + tag + "\ud800cd.txt", false))
        rejected { etaRasterAttachment("text/../../x", "hidden.xyz", "abc".toByteArray()) }
    }

    @Test fun capsAreInclusiveAndPartialReadsAreNeverSilentlyAccepted() {
        val out = ByteArrayOutputStream()
        val data = "example".toByteArray()
        copyEtaAttachment(ByteArrayInputStream(data), out, data.size) {}
        assertArrayEquals(data, out.toByteArray())
        rejected(EtaAttachmentFailure.TooLarge) {
            copyEtaAttachment(ByteArrayInputStream(data), ByteArrayOutputStream(), data.size - 1) {}
        }
        rejected(EtaAttachmentFailure.Unreadable) {
            copyEtaAttachment(ByteArrayInputStream(data), ByteArrayOutputStream(), 200, expected = 42) {}
        }
        val error = assertThrows(CancellationException::class.java) {
            copyEtaAttachment(ByteArrayInputStream(data), ByteArrayOutputStream(), 200) { throw CancellationException("stop") }
        }
        assertEquals("stop", error.message)
    }

    @Test fun imageBoundsRejectBombsAndScaleWhilePreservingPortraitOrLandscape() {
        assertEquals(1400 to 1050, etaAttachmentDimensions(4000, 3000))
        assertEquals(1050 to 1400, etaAttachmentDimensions(3000, 4000))
        assertEquals(13 to 4, etaAttachmentDimensions(13, 4))
        rejected(EtaAttachmentFailure.TooLarge) { etaAttachmentDimensions(8000, 8000) }
        rejected(EtaAttachmentFailure.TooLarge) { etaAttachmentDimensions(Int.MAX_VALUE, Int.MAX_VALUE) }
        rejected { etaAttachmentDimensions(0, 900) }
    }
}
