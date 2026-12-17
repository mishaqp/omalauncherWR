package dev.omalauncher.eta

import dev.omalauncher.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaComposerLayoutTest {
    @Test fun keepTheModelReadableAsOtherActionsAppear() {
        assertTrue(etaFitsComposerSettings(330f, 1f, access = false, capture = false, expand = false))
        assertTrue(etaFitsComposerSettings(330f, 1f, access = true, capture = false, expand = true))
        assertFalse(etaFitsComposerSettings(300f, 1.4f, access = true, capture = true, expand = true))
        assertFalse(etaFitsComposerSettings(192f, 1f, access = false, capture = false, expand = false))
        assertTrue(etaFitsComposerSettings(500f, 2f, access = true, capture = true, expand = true))
    }

    @Test fun aShortViewportReservesTheActionRowAndOneInputLineBeforeDraftDetails() {
        for (height in listOf(0f, 60f, 110f, 180f, 240f, 540f, 900f)) {
            for (scale in listOf(1f, 1.4f, 2f)) {
                val details = etaComposerDetailsHeight(height, scale)
                val controls = 48f + 14f + maxOf(40f, 14f + 23f * scale)
                assertTrue(details >= 0f)
                assertTrue(details <= height * .44f)
                assertTrue(height - details >= minOf(height, controls) - .01f)
            }
        }
        assertTrue(etaComposerDetailsHeight(240f, 2f) >= 48f)
        assertTrue(etaComposerDetailsHeight(540f, 1f) >= 180f)
    }

    @Test fun detailsStayAccessibleWithALargeFontAndARecoveryNoticeAboveTheKeyboard() {
        val available = 240f - etaChatNoticeLimit(240f, 1.8f)
        assertTrue(etaComposerDetailsHeight(available, 1.8f) >= 48f)
        assertEquals(1, etaComposerLineLimit(115f, 1f, expanded = true))
    }

    @Test fun aSmallLandscapeKeyboardLeavesRoomForBothScrollableStrips() {
        val notice = etaChatNoticeLimit(160f, 2f)
        assertTrue(notice >= 18f)
        assertTrue(etaComposerDetailsHeight(160f - notice, 2f) >= 18f)
    }

    @Test fun textOnlyClarificationsWarnAboutFilesEvenWhenTheQueueIsAvailable() {
        assertTrue(etaShowNextDraftNotice(running = true, hasFiles = true, clarify = true, canQueue = true))
        assertTrue(etaShowNextDraftNotice(running = true, hasFiles = true, clarify = false, canQueue = false))
        assertFalse(etaShowNextDraftNotice(running = true, hasFiles = true, clarify = false, canQueue = true))
        assertFalse(etaShowNextDraftNotice(running = false, hasFiles = true, clarify = false, canQueue = false))
        assertFalse(etaShowNextDraftNotice(running = true, hasFiles = false, clarify = true, canQueue = true))
    }

    @Test fun theQueueSheetAndButtonPrioritizeDeliveryAndReviewOverNetworkState() {
        assertEquals(R.string.eta_queue_sending, etaQueueTitle(sending = true, needsReview = false, offline = true))
        assertEquals(R.string.eta_queue_review, etaQueueTitle(sending = false, needsReview = true, offline = true))
        assertEquals(R.string.eta_queue_waiting_network, etaQueueTitle(sending = false, needsReview = false, offline = true))
        assertEquals(R.string.eta_queue_pending, etaQueueTitle(sending = false, needsReview = false, offline = false))
    }
}
