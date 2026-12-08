package dev.omalauncher.eta

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaWorkshopPreviewEditTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun markingOneCornerKeepsTheWholeMarkAndContextWithoutTheRestOfTheFrame() {
        val stroke = EtaImageStroke(listOf(EtaImagePoint(.04f, .08f), EtaImagePoint(.39f, .17f)))
        val region = etaWorkshopMarkedRegion(listOf(stroke))!!
        assertEquals(0f, region.left, .001f)
        assertEquals(0f, region.top, .001f)
        assertTrue(region.right in .42f.. .56f)
        assertTrue(region.bottom in .22f.. .35f)
        assertNull(etaWorkshopMarkedRegion(emptyList()))
    }

    @Test fun aTapAtTheEdgeStillGivesAUsableCrop() {
        val region = etaWorkshopMarkedRegion(listOf(EtaImageStroke(listOf(EtaImagePoint(.99f, .99f)))))!!
        val pixels = region.pixels(431, 700)!!
        assertEquals(431, pixels.x + pixels.width)
        assertEquals(700, pixels.y + pixels.height)
        assertTrue(pixels.width >= 90)
        assertTrue(pixels.height >= 140)
    }

    @Test fun thePreviewEditJoinsItsOwnDraftAndDoesNotPublishOrStartWork() = runBlocking {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val current = files.save(files.fresh(EtaWorkshopKind.Program).copy(
            source = """app "Calendar" { meta { owl: 8 }; Text { text: "Dates" } }"""))
        val session = EtaWorkshopSession(files, this)
        session.load()
        val other = session.newProject(EtaWorkshopKind.Game)
        session.draft(current.id, "Make the dates larger")
        session.draft(other.id, "Update the score")
        val image = EtaAttachment.Image("owl-preview-detail.jpg", byteArrayOf(1, 2, 3))
        assertTrue(session.attachPreviewEdit(current.id, current.source, image))
        assertEquals(listOf(image), session.state(current.id)?.screenshots)
        assertEquals("Make the dates larger", session.state(current.id)?.draft)
        assertEquals("Update the score", session.state(other.id)?.draft)
        assertTrue(session.state(other.id)?.screenshots.orEmpty().isEmpty())
        assertNull(session.state(current.id)?.stage)
        assertFalse(File(menu, current.fileName).exists())
        assertFalse(session.attachPreviewEdit(current.id, "stale source", image))
        assertEquals(listOf(image), session.state(current.id)?.screenshots)
        val existing = EtaAttachment.Image("reference.jpg", byteArrayOf(4, 5, 6))
        assertTrue(session.attachScreenshot(current.id, existing))
        assertFalse(session.attachPreviewEdit(current.id, current.source, image))
        assertEquals(listOf(image, existing), session.state(current.id)?.screenshots)
    }
}
