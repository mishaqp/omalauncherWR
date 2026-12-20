package dev.omalauncher.eta

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.home.etaPanelHeaderModel
import org.junit.Assert.*
import org.junit.Test

class EtaChatLayoutTest {
    @Test fun attachmentActionsOpenAboveTheComposerInsideTheWindow() {
        val window = IntSize(410, 875)
        val menu = IntSize(205, 211)
        val anchor = IntRect(10, 800, 400, 875)
        val position = EtaAttachmentPosition(12)
        assertEquals(IntOffset(22, 585), position.calculatePosition(anchor, window, LayoutDirection.Ltr, menu))
        assertEquals(IntOffset(183, 585), position.calculatePosition(anchor, window, LayoutDirection.Rtl, menu))
        for (rtl in LayoutDirection.entries) {
            for (width in 92..512 step 20) for (height in 90..940 step 30) {
                val point = position.calculatePosition(IntRect(-35, height - 220, width + 60, height),
                    IntSize(width, height), rtl, menu)
                assertTrue(point.x in 0..(width - menu.width).coerceAtLeast(0))
                assertTrue(point.y in 0..(height - menu.height).coerceAtLeast(0))
            }
        }
    }

    @Test fun drawerAndHeaderHaveRoomForReadingAndNavigationInCompactWindows() {
        assertEquals(282.9f, etaPaneWidth(410.dp, 1f).value, .05f)
        assertEquals(358.dp, etaPaneWidth(900.dp, 1.8f))
        assertFalse(etaPanelHeaderModel(230.dp, 1f))
        assertFalse(etaPanelHeaderModel(290.dp, 1.8f))
        assertTrue(etaPanelHeaderModel(326.dp, 1.1f))
        for (scale in listOf(.8f, 1f, 1.35f, 2f)) for (width in 94..720 step 8) {
            val actual = etaPaneWidth(width.dp, scale)
            assertTrue(actual.value in 0f..minOf(width.toFloat(), 358f))
            if (etaPanelHeaderModel(width.dp, scale)) assertTrue(width - 4 * 38 - 22 >= 112)
        }
    }

    @Test fun suggestionsUseAPairOfColumnsOnlyWithRoomForLabels() {
        assertEquals(2, etaSuggestionColumns(378f, 1f))
        assertEquals(1, etaSuggestionColumns(378f, 1.5f))
        assertEquals(1, etaSuggestionColumns(241f, .85f))
        assertEquals(2, etaSuggestionColumns(478f, 1.35f))
    }
}
