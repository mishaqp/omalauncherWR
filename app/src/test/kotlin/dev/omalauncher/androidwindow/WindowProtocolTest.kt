package dev.omalauncher.androidwindow

import org.junit.Assert.*
import org.junit.Test

class WindowProtocolTest {
    @Test fun diagnosticsNeverIncludeExternalMessages() {
        for (detail in listOf(null, "app.secret: input", "file/path", "ERROR\n", "A".repeat(57))) {
            assertEquals("FAILED", WindowProtocol.diagnostic(detail, "FAILED"))
        }
        assertEquals("TASK_QUERY", WindowProtocol.diagnostic("TASK_QUERY", "FAILED"))
    }

    @Test fun serviceAcceptsOnlyBoundedRasterRequests() {
        assertEquals(AndroidRaster(32, 4096, 60, 120), WindowProtocol.raster(32, 4096, 60, 120))
        for (raster in listOf(
            AndroidRaster(-1, 200, 320, 0), AndroidRaster(200, 4097, 320, 0),
            AndroidRaster(200, 300, 59, 0), AndroidRaster(200, 300, 961, 0),
            AndroidRaster(200, 300, 320, 999),
        )) {
            with(raster) {
                assertThrows(IllegalArgumentException::class.java) {
                    WindowProtocol.raster(width, height, dpi, refresh)
                }
            }
        }
    }
}
