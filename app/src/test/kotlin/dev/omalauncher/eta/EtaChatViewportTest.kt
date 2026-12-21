package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaChatViewportTest {
    @Test fun theStatusOpensTheTaskWhenTheComposerCannotFitItsControls() {
        assertFalse(etaTaskFitsInline(etaComposerDetailsHeight(120f, 2f)))
        assertFalse(etaTaskFitsInline(etaComposerDetailsHeight(140f, 2f)))
        assertTrue(etaTaskFitsInline(etaComposerDetailsHeight(160f, 2f)))
        assertTrue(etaTaskFitsInline(etaComposerDetailsHeight(140f, 1f)))
    }

    @Test fun anActiveTaskAndItsControlsShareOneLineOnAShortScreen() {
        for (height in listOf(160f, 180f, 200f)) {
            assertTrue(etaInlineTaskControls(height, 2f))
            assertTrue(etaComposerDetailsHeight(height, 2f) >= 38f)
        }
        assertFalse(etaInlineTaskControls(393f, 1f))
        assertFalse(etaInlineTaskControls(568f, 2f))
    }

    @Test fun enlargedMenusKeepADismissMarginAndDoNotShrinkOnExpansion() {
        assertEquals(211f, etaChatMenuWidth(393f, 1f, false), .01f)
        assertEquals(250f, etaChatMenuWidth(393f, 1f, true), .01f)
        assertTrue(etaChatMenuWidth(320f, 1.45f, false) >= 270f)
        for (window in listOf(160f, 240f, 320f, 600f)) {
            val basic = etaChatMenuWidth(window, 2f, false)
            val expanded = etaChatMenuWidth(window, 2f, true)
            assertTrue(basic in 0f..expanded)
            assertTrue(expanded <= window - 32f)
        }
    }

    @Test fun manualControlLeavesRoomForTheChatAndStopTargets() {
        for (row in listOf(168f, 208f, 254f, 320f)) {
            val limit = etaTakeoverMaxWidth(row)
            assertTrue(limit >= 40f)
            assertTrue(row - limit >= 54f + 40f)
        }
        assertEquals(0f, etaTakeoverMaxWidth(80f), 0f)
    }

    @Test fun restoringHistoryIgnoresTheExistingRevealAndFirstUnmeasuredViewport() {
        val events = EtaChatViewportEvents(4)
        assertFalse(events.reveal(4, jumping = false))
        assertFalse(events.followAfterScroll(following = false, scrolling = false, canScrollForward = false))
        assertFalse(events.followAfterScroll(following = false, scrolling = false, canScrollForward = true))
        assertTrue(events.reveal(5, jumping = false))
        assertFalse(events.reveal(5, jumping = false))
        assertFalse(events.reveal(6, jumping = true))
        assertFalse(events.reveal(6, jumping = false))
    }

    @Test fun finishingAScrollAtTheBottomResumesFollowingEvenOnTheLastFrame() {
        val events = EtaChatViewportEvents(0)
        assertTrue(events.followAfterScroll(following = true, scrolling = false, canScrollForward = true))
        assertFalse(events.followAfterScroll(following = true, scrolling = true, canScrollForward = true))
        assertTrue(events.followAfterScroll(following = false, scrolling = false, canScrollForward = false))
    }

    @Test fun keyboardAndImageResizeCanMoveTheBottomWithoutAddingARow() {
        val full = etaBottomTarget(9, 600, 120, following = true, canScrollForward = true)
        val keyboard = etaBottomTarget(9, 320, 120, following = true, canScrollForward = true)
        val image = etaBottomTarget(9, 320, 300, following = true, canScrollForward = true)
        assertEquals(8, full?.index)
        assertNotEquals(full, keyboard)
        assertNotEquals(keyboard, image)
        assertNull(etaBottomTarget(9, 320, 300, following = true, canScrollForward = false))
    }

    @Test fun neverPullTheReaderAwayFromHistoryOrScrollAnEmptyList() {
        assertNull(etaBottomTarget(9, 320, 120, following = false, canScrollForward = true))
        assertNull(etaBottomTarget(10, 320, 180, following = false, canScrollForward = true))
        assertNull(etaBottomTarget(1, 320, 1, following = true, canScrollForward = true))
        assertNull(etaBottomTarget(0, 0, 0, following = true, canScrollForward = true))
    }

    @Test fun largeNoticesDoNotTakeTheSpaceForSendAndStop() {
        assertTrue(etaChatNoticeLimit(600f, 1f) in 120f..220f)
        assertTrue(etaChatNoticeLimit(240f, 1.8f) in 36f..70f)
        assertTrue(etaChatNoticeLimit(160f, 2f) in 1f..38f)
        assertTrue(etaChatNoticeLimit(1f, 2f) in 0f..1f)
    }

    @Test fun aRunningArchProcessDoesNotMeanCodexIsConnected() {
        val opening = EtaRunTelemetry(0L, codex = EtaCodexProgress())
        val ready = opening.copy(agentReady = 1L, turnAccepted = 2L)
        val retry = ready.copy(codex = EtaCodexProgress(retrying = true), retryIssue = EtaDiagnosticsIssue.Network)
        assertEquals(EtaArchConnection.Starting, etaHeaderConnection(false, true, false, opening))
        assertEquals(EtaArchConnection.Ready, etaHeaderConnection(false, true, false, ready))
        assertEquals(EtaArchConnection.Reconnecting, etaHeaderConnection(false, true, false, retry))
        assertEquals(EtaArchConnection.Offline, etaHeaderConnection(false, true, true, retry))
        assertEquals(EtaArchConnection.Disconnected, etaHeaderConnection(false, false, true, retry))
        assertEquals(EtaArchConnection.Connecting, etaHeaderConnection(true, false, false, null))
        assertEquals(EtaArchConnection.Ready, etaHeaderConnection(false, true, false, retry.copy(ended = 500L)))
    }
}
