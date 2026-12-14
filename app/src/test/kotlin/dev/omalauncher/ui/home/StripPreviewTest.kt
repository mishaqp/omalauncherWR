package dev.omalauncher.ui.home

import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import dev.omalauncher.widgets.PanelKind
import org.junit.Assert.assertEquals
import org.junit.Test

class StripPreviewTest {
    @Test fun widgetBarsUseTheRequestedShortAxisAndClampBeforeConvertingToPixels() {
        assertEquals(112, panelWidgetExtent(4 to 2, false, 56, 240))
        assertEquals(224, panelWidgetExtent(4 to 2, true, 56, 240))
        assertEquals(96, panelWidgetExtent(4 to 2, false, 56, 96))
        assertEquals(150, panelWidgetExtent(Int.MAX_VALUE to 1, true, 168, 150))
    }

    @Test fun staticDocksAndCombinedPanelsFollowThePhysicalRailWithoutAnAndroidSource() {
        for (slot in listOf(PanelKind.DOCK, PanelKind.COMBINED)) {
            assertEquals(AbsoluteAlignment.CenterLeft, stripPreviewAlignment(slot, HomeSide.Left))
            assertEquals(AbsoluteAlignment.CenterRight, stripPreviewAlignment(slot, HomeSide.Right))
        }
    }

    @Test fun noRailAndTheSummaryKeepTheHorizontalPreview() {
        for (slot in PanelKind.entries) assertEquals(Alignment.BottomCenter, stripPreviewAlignment(slot, null))
        for (side in HomeSide.entries) {
            assertEquals(Alignment.BottomCenter, stripPreviewAlignment(PanelKind.NOW, side))
            assertEquals(Alignment.BottomCenter, stripPreviewAlignment(null, side))
        }
    }
}
