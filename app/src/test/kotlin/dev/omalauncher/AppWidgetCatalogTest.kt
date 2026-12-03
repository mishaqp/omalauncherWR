package dev.omalauncher

import android.appwidget.AppWidgetProviderInfo
import android.appwidget.AppWidgetProviderInfo.RESIZE_HORIZONTAL
import android.appwidget.AppWidgetProviderInfo.RESIZE_VERTICAL
import android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL
import android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
import android.content.ComponentName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppWidgetCatalogTest {
    @Test fun widgetWithNoLaterConfigurationOpensItsSettingsOnAdd() {
        val provider = AppWidgetProviderInfo().apply {
            configure = ComponentName("example", "example.Configure")
            widgetFeatures = WIDGET_FEATURE_CONFIGURATION_OPTIONAL
        }
        assertTrue(needsAppWidgetConfiguration(provider, 31))
    }

    @Test fun newHostsCanSkipConfigurationWhenItIsOptionalAndAvailableLater() {
        val provider = AppWidgetProviderInfo().apply {
            configure = ComponentName("example", "example.Configure")
            widgetFeatures = WIDGET_FEATURE_CONFIGURATION_OPTIONAL or WIDGET_FEATURE_RECONFIGURABLE
        }
        assertFalse(needsAppWidgetConfiguration(provider, 31))
        assertTrue(needsAppWidgetConfiguration(provider, 30))
    }

    @Test fun legacySizeIncludesTheSpaceTakenByHostPadding() {
        val spans = widgetGridSize(provider(), Triple(60f, 60f, 6), 6 to 8, false, 16 to 16)
        assertEquals(3 to 2, spans.initial)
        assertEquals(2 to 1, spans.minimum)
    }

    @Test fun newMetadataCanRequestADifferentInitialSizeWithinTheGrid() {
        val spans = widgetGridSize(provider(), Triple(60f, 60f, 6), 6 to 8, false, 16 to 16, target = 4 to 3)
        assertEquals(4 to 3, spans.initial)
        assertEquals(2 to 1, spans.minimum)
    }

    @Test fun targetLargerThanTheProviderAllowsFallsBackToPixelDefaults() {
        val spans = widgetGridSize(provider(), Triple(60f, 60f, 6), 6 to 8, false, 16 to 16, target = 4 to 3, maxResize = 130 to 180)
        assertEquals(3 to 2, spans.initial)
    }

    @Test fun landscapeTargetUsesPhysicalAxesAndFitsTheLogicalGrid() {
        val spans = widgetGridSize(provider(), Triple(60f, 80f, 6), 3 to 6, true, 16 to 16, target = 5 to 2)
        assertEquals(2 to 5, spans.initial)
        assertEquals(1 to 2, spans.minimum)
    }

    private fun provider() = AppWidgetProviderInfo().apply {
        minWidth = 108
        minHeight = 66
        minResizeWidth = 48
        minResizeHeight = 30
        resizeMode = RESIZE_HORIZONTAL or RESIZE_VERTICAL
    }
}
