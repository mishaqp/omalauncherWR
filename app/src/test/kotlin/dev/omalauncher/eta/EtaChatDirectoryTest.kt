package dev.omalauncher.eta

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaChatDirectoryTest {
    private val sent = EtaConversationSummary("a", "Clock", "Previous reply", pinned = true)
    private val queued = EtaConversationSummary("a", "", "Adjust colours")
    private val other = EtaConversationSummary("b", "Weather", "Sunny")

    @Test fun anExistingChatKeepsItsTitlePinAndOrderWhileItsDraftIsSearchable() = runBlocking {
        val directory = EtaChatDirectory({ listOf(sent, other) }, { listOf(queued) })
        directory.refresh()
        assertEquals(listOf(sent.copy(preview = queued.preview), other), directory.conversations)
        directory.showDraft(sent.id, "Live adjustment")
        val current = directory.conversations.first()
        assertTrue(etaHistorySummaryMatches(current, current.title, "live adjustment"))
        directory.showDraft(sent.id, "")
        assertEquals(sent, directory.conversations.first())
        directory.showDraft(sent.id, null)
        assertEquals(queued.preview, directory.conversations.first().preview)
    }

    @Test fun aBrokenDraftIndexDoesNotHideHealthyHistoryAndCanBeReadAgain() {
        var damaged = true
        val directory = EtaChatDirectory({ listOf(sent, other) }, {
            if (damaged) throw IOException("draft index")
            listOf(queued)
        })
        assertThrows(IOException::class.java) { runBlocking { directory.refresh() } }
        assertEquals(listOf(sent, other), directory.conversations)
        damaged = false
        runBlocking { directory.refresh() }
        assertEquals(queued.preview, directory.conversations.first().preview)
    }

    @Test fun anUnreadableArchiveDoesNotHideUnsentConversations() {
        val directory = EtaChatDirectory({ throw IOException("history") }, { listOf(queued) })
        assertThrows(IOException::class.java) { runBlocking { directory.refresh() } }
        assertEquals(listOf(queued), directory.conversations)
    }

    @Test fun blankDraftSettingsDoNotMaskASavedReply() = runBlocking {
        val directory = EtaChatDirectory({ listOf(sent) }, { listOf(queued.copy(preview = "")) })
        directory.refresh()
        assertEquals(listOf(sent), directory.conversations)
    }

    @Test fun liveSearchRedactsBeforeShorteningThePreview() {
        val directory = EtaChatDirectory({ emptyList() }, { emptyList() })
        val secret = "private-key-1234567890"
        directory.showDraft("c", "a".repeat(132) + secret, listOf(EtaConfig(secret, "model")))
        assertTrue("private" !in directory.conversations.single().preview)
    }
}
