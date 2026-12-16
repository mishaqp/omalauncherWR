package dev.omalauncher.androidwindow

import org.junit.Assert.*
import org.junit.Test

class AndroidWindowSettingsTest {
    private val defaults = AndroidWindowSettings()

    @Test fun previousVersionAndBadPreferencesLeavePrivilegesOff() {
        for (raw in listOf(
            null, "", "{", "[]",
            """{"v":1,"data":{"enabled":true,"method":"unknown"}}""",
            """{"v":1,"data":{"enabled":"true","method":"Root"}}""",
            """{"v":1,"data":{"enabled":true}}""",
        )) assertFalse(AndroidWindowSettings.decode(raw).enabled)
    }

    @Test fun preferencesRetainExplicitMethodAndValidateNumericOptions() {
        for (method in AndroidMethod.entries) {
            val value = AndroidWindowSettings(true, method, 75, 240, 90)
            assertEquals(value, AndroidWindowSettings.decode(value.encode()))
        }
        val invalid = AndroidWindowSettings(false, AndroidMethod.Auto, -1, 2000, 1000)
        assertEquals(defaults, AndroidWindowSettings.decode(invalid.encode()))
    }

    @Test fun scalePreservesLogicalSizeAndRespectsDpiOverride() {
        val full = defaults.copy(density = 360, refresh = 90)
        val half = full.copy(scale = 50)
        assertEquals(AndroidRaster(800, 1200, 360, 90), full.raster(800, 1200, 440, 37))
        assertEquals(AndroidRaster(400, 600, 180, 90), half.raster(800, 1200, 440, 34))
        assertEquals(AndroidRaster(400, 600, 180, 0), half.raster(800, 1200, 440, 33))
    }

    @Test fun autoDensityFitsNarrowAndShortTilesAndBoundsAllocation() {
        assertEquals(177, defaults.raster(354, 704, 440, 37).dpi)
        assertEquals(200, defaults.raster(710, 300, 440, 37).dpi)
        assertEquals(440, defaults.raster(1200, 2600, 440, 37).dpi)
        assertEquals(AndroidRaster(4096, 2048, 220, 0), defaults.raster(8192, 4096, 440, 37))
        assertEquals(AndroidRaster(32, 32, 60, 0), defaults.raster(1, 2, 440, 37))
    }

    @Test fun liveResizingIsDistinctFromReleasingTheCurrentWindow() {
        val active = defaults.copy(enabled = true)
        assertFalse(active.releasesWindow(active.copy(scale = 75, density = 320)))
        assertTrue(active.releasesWindow(active.copy(refresh = 60)))
        assertTrue(active.releasesWindow(active.copy(method = AndroidMethod.Shizuku)))
        assertTrue(active.releasesWindow(defaults))
    }
}
