package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaChatViewportTest {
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
