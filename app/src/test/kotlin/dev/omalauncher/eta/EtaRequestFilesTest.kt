package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaRequestFilesTest {
    private val source = EtaAttachment.Image("screen.jpg", byteArrayOf(-1, -40, 8, -1, -39))
    private val detail = EtaAttachment.Image("screen-detail.jpg", byteArrayOf(-1, -40, 3, -1, -39))
    private val notes = EtaAttachment.Text("notes.txt", "Example")

    @Test fun anInterruptedReplyCannotFallBackToAPreviousTaskOrAnOlderImageSet() {
        val original = EtaMessage("user", "Analyze", attachmentNames = listOf(source.name), imageAttachmentNames = listOf(source.name))
        val clarification = EtaMessage("user", "Check brightness", liveClarification = true)
        val withoutPhoto = EtaMessage("user", "Continue", recoveryContinuation = true)
        for (text in listOf("", "Continue", "Продолжай")) {
            val draft = EtaDraft(text)
            fun plan(vararg rows: EtaMessage) =
                etaDraftFiles(draft, rows.toList(), listOf(source), interrupted = true, canAttachImages = true)
            assertEquals(listOf(source), plan(original, clarification).items)
            assertTrue(plan(original, withoutPhoto).items.isEmpty())
            assertTrue(plan(original, EtaMessage("user", "Another task")).items.isEmpty())
            assertTrue(plan(original, EtaMessage(ETA_CONTEXT_BRIEF_ROLE, "Summary")).items.isEmpty())
        }
    }

    @Test fun recoveryButtonCannotConsumeAttachmentsFromAnUnsentRequest() {
        val history = listOf(EtaMessage("user", "Analyze", attachmentNames = listOf(source.name), imageAttachmentNames = listOf(source.name)))
        val draft = EtaDraft("Another question", listOf(notes, detail), referenceOverride = true)
        val quoted = EtaDraft(attachments = listOf(notes), quote = EtaQuote(0, "0".repeat(64), "Other task"))
        fun resume(pending: EtaDraft) = etaDraftFiles(pending.forSavedResume(), history, listOf(source), true, true)
        for (unrelated in listOf(draft, quoted, draft.copy(attachments = emptyList()))) {
            val request = unrelated.forSavedResume()
            assertTrue(request.attachments.isEmpty())
            assertEquals(EtaOutgoingFiles(emptyList(), false), resume(unrelated))
        }
        assertEquals(listOf(notes, detail), draft.attachments)
        assertEquals(listOf(source), resume(EtaDraft()).items)
        assertTrue(resume(EtaDraft(referenceOverride = false)).items.isEmpty())
        assertEquals(listOf(notes), resume(EtaDraft(attachments = listOf(notes))).items)
        assertEquals(listOf(detail), resume(EtaDraft("Продолжай", listOf(detail))).items)
    }

    @Test fun newlySelectedFilesWinOverAutomaticReuseAndThePreviewMatchesTheWire() {
        val history = listOf(EtaMessage("user", "Analyze", attachmentNames = listOf(source.name), imageAttachmentNames = listOf(source.name)))
        fun plan(draft: EtaDraft, supported: Boolean = true) = etaDraftFiles(draft, history, listOf(source), true, supported)
        assertEquals(listOf(notes), plan(EtaDraft(attachments = listOf(notes))).items)
        assertEquals(listOf(notes, source), plan(EtaDraft(attachments = listOf(notes), referenceOverride = true)).items)
        assertTrue(plan(EtaDraft(referenceOverride = true), supported = false).items.isEmpty())
        val chosen = plan(EtaDraft(attachments = listOf(detail), referenceOverride = true))
        assertEquals(EtaOutgoingFiles(listOf(detail), false), chosen)
        val wire = etaAttachmentMessage("Continue", chosen.items, EtaProviderId.CODEX)
        val images = wire.getJSONArray("content").let { parts ->
            (0 until parts.length()).mapNotNull { parts.getJSONObject(it).optJSONObject("image_url")?.getString("url") }
        }
        assertEquals(listOf("data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(detail.jpeg)), images)
    }

    @Test fun previewSharesTheSendPlanAndShowsSavedReferencesOnlyWhenIncluded() {
        assertEquals(EtaOutgoingFiles(listOf(notes), false), etaOutgoingFiles(listOf(notes), listOf(source), false))
        assertEquals(EtaOutgoingFiles(listOf(notes, source), true), etaOutgoingFiles(listOf(notes), listOf(source), true))
        assertEquals(EtaOutgoingFiles(listOf(detail), false), etaOutgoingFiles(listOf(notes), listOf(source), true, review = detail))
    }

    @Test fun namesWithoutDataAndStoredImagesAreReportedSeparately() {
        val past = listOf(
            EtaMessage("user", "", attachmentNames = listOf("lost.jpg"), imageAttachmentNames = listOf("lost.jpg")),
            EtaMessage("user", "", attachmentNames = listOf("screen-detail.jpg"), imageAttachmentNames = listOf("screen-detail.jpg"),
                imageSetId = "saved"),
            EtaMessage("user", "", attachmentNames = listOf("notes.txt", "screen.jpg"), imageAttachmentNames = listOf("screen.jpg")),
        )
        val preview = etaPastFiles(past, listOf(source))
        assertEquals(listOf("notes.txt", "lost.jpg"), preview.namesOnly)
        assertEquals(listOf("screen.jpg", "screen-detail.jpg"), preview.savedImages)
    }

    @Test fun theFullImageAndItsCropAreBothInTheWireMessageWithoutDroppingText() {
        val files = checkNotNull(etaCropAttachments(listOf(notes), source)) + detail
        val plan = etaOutgoingFiles(files, emptyList(), false)
        val content = etaAttachmentMessage("Look at this", plan.items, EtaProviderId.CODEX).getJSONArray("content")
        val images = (0 until content.length()).map(content::getJSONObject).filter { it.optString("type") == "image_url" }
        assertEquals(2, images.size)
        val encoder = java.util.Base64.getEncoder()
        assertEquals(listOf(source, detail).map { "data:image/jpeg;base64," + encoder.encodeToString(it.jpeg) },
            images.map { it.getJSONObject("image_url").getString("url") })
        val alreadyAttached = source.copy(jpeg = source.jpeg.copyOf())
        assertEquals(listOf(notes, alreadyAttached), etaCropAttachments(listOf(notes, alreadyAttached), source))
        assertNull(etaCropAttachments(listOf(detail), source))
        assertNull(etaCropAttachments(listOf(notes, notes.copy(name = "other.txt")), source))
    }

    @Test fun aDragInEitherDirectionSelectsTheSamePixelsAndClampsToImageEdges() {
        val expected = EtaImagePixels(200, 125, 400, 250)
        assertEquals(expected, EtaImageRegion.drag(.25f, .25f, .75f, .75f).pixels(800, 500))
        assertEquals(expected, EtaImageRegion.drag(.75f, .75f, .25f, .25f).pixels(800, 500))
        assertEquals(EtaImagePixels(0, 0, 800, 500), EtaImageRegion.drag(-.2f, -.3f, 1.5f, 1.4f).pixels(800, 500))
        assertNull(EtaImageRegion.drag(.5f, .5f, .5f, .5f).pixels(800, 500))
    }
}
