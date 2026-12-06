package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaImageEditingTest {
    @Test fun smallCropKeepsOriginalScreenshotPixelsInsteadOfSamplingTheOutboundJpeg() {
        val region = EtaImageRegion.drag(.25f, .25f, .75f, .5f)
        val original = checkNotNull(etaImageCropViewport(1440, 3200, region))
        val jpeg = checkNotNull(etaImageCropViewport(630, 1400, region))
        assertEquals(EtaImageViewport(1440, 3200, EtaImagePixels(360, 800, 720, 800)), original)
        assertEquals(EtaImagePixels(157, 350, 316, 350), jpeg.crop)
    }

    @Test fun cropUsesTheOrientedCanvasAndBoundsLargeIntermediateTargets() {
        val region = EtaImageRegion.drag(.25f, .25f, .5f, .75f)
        val landscape = checkNotNull(etaImageCropViewport(3200, 1440, region))
        assertEquals(EtaImagePixels(800, 360, 800, 720), landscape.crop)
        val tall = checkNotNull(etaImageCropViewport(1024, 32768, region))
        assertTrue(tall.height <= 8192)
        val large = checkNotNull(etaImageCropViewport(7000, 6300, EtaImageRegion(.125f, .125f, .25f, .25f)))
        assertTrue(large.width * large.height <= 8_500_000)
        val full = checkNotNull(etaImageCropViewport(3840, 2160, EtaImageRegion(0f, 0f, 1f, 1f)))
        assertTrue(checkNotNull(full.crop).width <= ETA_ATTACHMENT_IMAGE_EDGE)
    }

    @Test fun invalidOrEmptyDrawingGeometryCannotBeApplied() {
        assertNull(EtaImageRegion(Float.NaN, 0f, 1f, 1f).pixels(100, 100))
        assertNull(EtaImageRegion(.5f, 0f, .5f, 1f).pixels(100, 100))
        assertNull(EtaImageRegion(.7f, 0f, .2f, 1f).pixels(100, 100))
        assertNull(EtaImagePoint.normalized(10f, 10f, 0, 100))
        assertNull(EtaImagePoint.normalized(Float.POSITIVE_INFINITY, 0f, 100, 100))
        assertThrows(IllegalArgumentException::class.java) { EtaImageStroke(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { EtaImagePoint(1.1f, .2f) }
        assertThrows(IllegalArgumentException::class.java) { EtaImageEditSource(ByteArray(0)) }
    }

    @Test fun markerMapsToTheSameImagePointAcrossDisplaySizesAndClipsAtTheEdge() {
        val point = EtaImagePoint(.25f, .75f)
        assertEquals(point, EtaImagePoint.normalized(100f, 600f, 400, 800))
        assertEquals(point, EtaImagePoint.normalized(360f, 2400f, 1440, 3200))
        assertEquals(EtaImagePoint(0f, 1f), EtaImagePoint.normalized(-1f, 1600f, 400, 800))
        assertEquals(listOf(point), EtaImageStroke(listOf(point)).points)
    }

    @Test fun longMarkerStrokesUseBoundedSamplingAndKeepTheirEndsAndOrder() {
        val points = mutableListOf<EtaImagePoint>()
        repeat(30_001) { points.appendEtaImagePoint(EtaImagePoint(it / 30_000f, .5f)) }
        points.appendEtaImagePoint(points.last())
        val stroke = EtaImageStroke(points)
        assertTrue(stroke.points.size < ETA_IMAGE_MAX_STROKE_POINTS)
        assertEquals(EtaImagePoint(0f, .5f), stroke.points.first())
        assertEquals(EtaImagePoint(1f, .5f), stroke.points.last())
        assertTrue(stroke.points.zipWithNext().all { (left, right) -> left.x < right.x })
    }
}
