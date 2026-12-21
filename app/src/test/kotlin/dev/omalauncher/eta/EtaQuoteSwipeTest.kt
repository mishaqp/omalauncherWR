package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaQuoteSwipeTest {
    private fun swipe(outgoing: Boolean = false, rtl: Boolean = false) =
        EtaQuoteSwipe(outgoing, rtl, slop = 8f, threshold = 48f)

    @Test fun swipeInwardsFromEitherSideMirrorsForRtlAndCommitsOnlyOnRelease() {
        for (rtl in listOf(false, true)) for (user in listOf(false, true)) {
            val direction = if (rtl == user) 1f else -1f
            val drag = swipe(user, rtl)
            assertEquals(EtaQuoteStep.Wait, drag.update(7f * direction, 0f))
            assertEquals(EtaQuoteStep.Drag, drag.update(56f * direction, 4f))
            assertEquals(48f * direction, drag.offset, .01f)
            assertTrue(drag.armed)
            assertEquals(EtaQuoteStep.Reply, drag.update(56f * direction, 4f, up = true))
            assertEquals(EtaQuoteStep.Ignore, drag.update(68f * direction, 3f, up = true))
            assertEquals(EtaQuoteStep.Ignore, swipe(user, rtl).update(-56f * direction, 4f))
        }
    }

    @Test fun shortDragsAndPullingBackDisarmTheReply() {
        val drag = swipe()
        assertEquals(EtaQuoteStep.Drag, drag.update(11f, 0f))
        assertEquals(3f, drag.offset, .01f)
        assertFalse(drag.armed)
        drag.update(800f, 0f)
        assertTrue(drag.armed)
        assertTrue(drag.offset in 48f..72f)
        drag.update(42f, 2f)
        assertFalse(drag.armed)
        assertEquals(EtaQuoteStep.Reset, drag.update(40f, 3f, up = true))
        assertEquals(EtaQuoteStep.Ignore, swipe().update(60f, 0f, up = true))
    }

    @Test fun verticalScrollDiagonalMotionAndLongPressStayWithTheirOriginalHandlers() {
        assertEquals(EtaQuoteStep.Ignore, swipe().update(2f, 34f))
        assertEquals(EtaQuoteStep.Ignore, swipe().update(19f, 18f))
        assertEquals(EtaQuoteStep.Ignore, swipe().update(60f, 0f, held = true))
        val drag = swipe()
        drag.update(60f, 4f)
        assertEquals(EtaQuoteStep.Drag, drag.update(62f, 2f, held = true))
        assertEquals(EtaQuoteStep.Ignore, drag.update(65f, 90f))
        assertEquals(EtaQuoteStep.Ignore, drag.update(72f, 0f, up = true))
    }

    @Test fun consumedScrollMultiTouchAndCancellationCannotReplyEvenBeyondThreshold() {
        val scroll = swipe()
        assertEquals(EtaQuoteStep.Ignore, scroll.update(16f, 2f, interrupted = true))
        assertEquals(EtaQuoteStep.Ignore, scroll.update(80f, 2f, up = true))
        for (up in listOf(false, true)) {
            val drag = swipe()
            drag.update(80f, 0f)
            assertTrue(drag.armed)
            assertEquals(EtaQuoteStep.Ignore, drag.update(80f, 1f, interrupted = true, up = up))
            assertEquals(EtaQuoteStep.Ignore, drag.update(80f, 1f, up = true))
        }
    }
}
