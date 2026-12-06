package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class EtaConversationInputsTest {
    @Test
    fun aProfileSelectionDoesNotFollowAnotherConversationsDefault() {
        val first = EtaConfig("key-test", "model-a")
        val second = EtaConfig("key-test", "model-b")
        val profiles = EtaProfiles(second.profileKey, listOf(first, second))
        assertEquals(first, profiles.forConversation(first.profileKey))
        assertEquals(second, profiles.forConversation(null))
        assertNull(profiles.copy(profiles = listOf(second)).forConversation(first.profileKey))
    }

    @Test
    fun checkpointConsumesOnlyTheTextAndFileInstancesThatWereSent() {
        val sent = EtaAttachment.Text("file.txt", "old")
        val added = EtaAttachment.Text("file.txt", "old")
        val request = EtaDraft("already sent", listOf(sent), referenceOverride = true)
        val newer = EtaDraft("next message", listOf(sent, added), referenceOverride = false)
        val remaining = etaConsumeSentDraft(request, newer)
        assertEquals(newer.text, remaining.text)
        assertEquals(false, remaining.referenceOverride)
        assertSame(added, remaining.attachments.single())
        assertEquals(EtaDraft(), etaConsumeSentDraft(request, request))
    }

    @Test
    fun recoveryUsesTheMostRecentImageOfTheInterruptedRequestOnly() {
        val original = EtaMessage("user", "look", imageAttachmentNames = listOf("clock.jpg"), imageSetId = "original")
        val clarification = EtaMessage("user", "number two", liveClarification = true)
        val recovery = EtaMessage("user", "continue", recoveryContinuation = true)
        val newerRecovery = recovery.copy(imageAttachmentNames = listOf("zoom.jpg"), imageSetId = "zoom")
        assertSame(original, etaCheckpointImageRequest(listOf(original, clarification, recovery)))
        assertSame(newerRecovery, etaCheckpointImageRequest(listOf(original, clarification, recovery, newerRecovery)))
        assertNull(etaCheckpointImageRequest(listOf(original, EtaMessage("user", "unrelated"))))
    }

    @Test
    fun toolUpdatesMatchIdsEvenWhenTwoToolsHaveTheSameTitle() {
        val left = EtaToolCard("read", EtaToolStatus.Running, "first", "one")
        val right = EtaToolCard("read", EtaToolStatus.Running, "second", "two")
        val both = etaApplyToolUpdate(etaApplyToolUpdate(emptyList(), left), right)
        val changed = etaApplyToolUpdate(both, right.copy(status = EtaToolStatus.Done, text = "result"))
        assertEquals(listOf(left, right.copy(status = EtaToolStatus.Done, text = "result")), changed)
        assertSame(changed, etaApplyToolUpdate(changed, right))
        val failed = etaApplyToolUpdate(changed, left.copy(status = EtaToolStatus.Failed, text = null))
        assertEquals("first", failed.first().text)
        assertEquals(EtaToolStatus.Failed, failed.first().status)
    }

    @Test
    fun markerCanReplaceItsOriginalEvenWhenTheQueueIsFull() {
        val left = EtaAttachment.Image("first.jpg", byteArrayOf(1))
        val right = EtaAttachment.Image("second.jpg", byteArrayOf(2))
        val full = listOf(left, EtaAttachment.Text("text.txt", "example"), right)
        assertEquals(2, etaMarkupSlot(full, right))
        assertNull(etaMarkupSlot(full, right.copy()))
        assertEquals(1, etaMarkupSlot(listOf(left), right))
    }
}
