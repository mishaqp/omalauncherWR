package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.Json
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class KwgtCaptureTest {
    @Test fun resolvesWidgetPageFaceAndCurrentWithoutConfusingNegativePagesWithIds() {
        assertEquals(KwgtCaptureTarget.Widget(172), parse("172").target)
        assertEquals(KwgtCaptureTarget.Page(-1), parse("page:-1").target)
        assertEquals(KwgtCaptureTarget.Face("Янтарь.owl"), parse("Янтарь.owl").target)
        assertEquals(KwgtCaptureTarget.Current, parse("current").target)
        assertEquals(KwgtCaptureRequest(KwgtCaptureTarget.Widget(172), true, "before-1"), parse("172", "--label", "before-1", "--series"))
    }

    @Test fun rejectsPathsDuplicateOptionsAndInvalidIds() {
        listOf(
            emptyList(), listOf("0"), listOf("-1"), listOf("2147483648"), listOf("page:"),
            listOf("../amber.owl"), listOf("/tmp/amber.owl"), listOf("foo\\amber.owl"), listOf("bad\nname.owl"),
            listOf("172", "--label", "../after"), listOf("172", "--label"), listOf("172", "--output", "/tmp/image.png"),
            listOf("172", "--series", "--series"), listOf("172", "--label", "x", "--label", "y"),
        ).forEach { assertNull(it.toString(), KwgtCaptureRequest.parse(it)) }
    }

    @Test fun cropUsesTheSameScaledFrameAndNeverRoundsOutsideTheBitmap() {
        val screen = KwgtCaptureSize(1080, 2400)
        val output = fitKwgtCaptureSize(screen.width, screen.height, 1600, 1600)
        assertEquals(KwgtCaptureSize(720, 1600), output)
        assertEquals(KwgtCaptureBox(60, 200, 660, 240), KwgtCaptureBox(90, 300, 990, 360).scaled(screen, output))
        assertEquals(KwgtCaptureBox(719, 1599, 720, 1600), KwgtCaptureBox(1079, 2399, 1080, 2400).scaled(screen, output))
        assertEquals(KwgtCaptureSize(216, 43), fitKwgtCaptureSize(900, 180, 216, 176))
        assertEquals(KwgtCaptureSize(40, 30), fitKwgtCaptureSize(40, 30, 216, 176))
    }

    @Test fun delayedFramesAreMissedRatherThanBackdatedOrTakenInABurst() {
        assertEquals(6_000L, kwgtCaptureSlotMs(KWGT_CAPTURE_SAMPLES - 1))
        assertEquals(KWGT_CAPTURE_DURATION_MS, kwgtCaptureSlotMs(KWGT_CAPTURE_SAMPLES - 1))
        assertTrue(kwgtCaptureSlotOpen(1, 499))
        assertFalse(kwgtCaptureSlotOpen(1, 500))
        assertTrue(kwgtCaptureSlotOpen(3, 810))
        assertFalse(kwgtCaptureSlotOpen(24, 6_250))
    }

    @Test fun theReceiptSeparatesRealPixelsFromPreviewAndPartialTimingFromComplete() {
        val base = File("/internal/omalauncher-kwgt-live-test")
        val images = KwgtCaptureImage.entries.associateWith { KwgtCaptureFile(File(base, it.filename), 720, 1600, 24512L) }
        val capture = KwgtCapture(
            parse("172", "--series", "--label", "after"), Screen.MAIN, -1, listOf(-1), 172, "amber-face.owl", true,
            listOf(KwgtCaptureSample(0, 0, 1_800_000_000_000L), KwgtCaptureSample(2, 519, 1_800_000_000_519L)), images,
        )
        val report = JSONObject(checkNotNull(Json.write(capture.report())))
        assertEquals("launcher_window", report.getString("source"))
        assertFalse(report.has("previewStatus"))
        assertEquals("partial", report.getString("captureStatus"))
        assertEquals("after", report.getString("label"))
        assertEquals(172, report.getInt("id"))
        assertTrue(report.getBoolean("systemWallpaperOutsideWindow"))
        assertFalse(report.getBoolean("systemOverlaysIncluded"))
        assertEquals(23, report.getInt("missedSamples"))
        assertEquals(519L, report.getLong("observedDurationMs"))
        assertEquals(2, report.getJSONArray("samples").getJSONObject(1).getInt("slot"))
        assertEquals("/run/user/0/omalauncher-kwgt-live-test/series.png",
            report.getJSONObject("images").getJSONObject("series").getString("path"))
        assertEquals(listOf("series.png", "widget.png"), capture.nativeAttachments.map(File::getName))
        assertEquals(listOf("widget.png", "home.png"), capture.copy(request = parse("172")).nativeAttachments.map(File::getName))
    }

    @Test fun keepsRecentBeforeAndAfterSetsButBoundsTheArchDirectory() {
        val now = 5_000_000L
        val entries = (1..13).map { "set-$it" to now - it * 100 } +
            ("expired" to now - KWGT_CAPTURE_RETENTION_MS)
        assertEquals(listOf("set-12", "set-13", "expired"), kwgtCaptureExpirations(entries.reversed(), now))
        assertEquals(listOf("expired"), kwgtCaptureExpirations(entries.take(2) + entries.last(), now))
    }

    private fun parse(vararg args: String) = requireNotNull(KwgtCaptureRequest.parse(args.toList()))
}
