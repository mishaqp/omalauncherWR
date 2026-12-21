package dev.omalauncher.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProblemCaptureTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun expiredFrameWindowClosesOnceEvenIfClocksChangeBeforeTheTimerRuns() {
        val window = ProblemWindow(1_000_000, 10_000)
        for ((wall, elapsed) in listOf(1_300_000L to 12_500L, 999_999L to 12_500L, 1_005_000L to 310_000L)) {
            val closed = mutableListOf<ProblemWindow>()
            val limit = ProblemFrames(window) { closed.add(it) }
            val frames = FrameCounts()
            frames.refreshRate(90f)
            fun sample(now: Long, uptime: Long) {
                if (limit.accepts(now, uptime)) frames.add(12_000_000, 11_000_000, 0)
            }
            sample(1_001_000, 11_000)
            assertTrue(closed.isEmpty())
            sample(wall, elapsed)
            sample(1_004_000, 14_000)
            assertSame(window, closed.single())
            assertEquals(1, frames.snapshot().drawn)
        }
    }

    @Test fun stoppedCaptureRetainsPerScreenFrameRatesAfterEventRotationAndFiltersEta() {
        val root = temp.newFolder()
        val capture = ProblemCapture(root, 211, 37)
        val window = ProblemWindow(1_000, 1_000)
        capture.start(window)
        val frames = FrameCounts()
        frames.refreshRate(120f)
        frames.add(12_000_000, 8_000_000, 0, drawNs = 6_000_000)
        val rates = frames.snapshot().byHz
        capture.recordFrames(window, Area.Home, rates)
        capture.recordFrames(window, Area.Eta, rates)
        repeat(SESSION_LIMIT + 10) { capture.record(window, LauncherEvent(it.toLong(), Area.Pages, Signal.Selected)) }
        capture.finish(2_000, 2_000)
        capture.recordFrames(window, Area.Home, rates)
        val restored = ProblemCapture(root, 211, 37).apply { load() }.report()!!.sessions.single()
        val data = restored.json(includeEta = false)
        val groups = data.getJSONObject("frame_rates")
        assertFalse(groups.has("Eta"))
        assertTrue(restored.json().getJSONObject("frame_rates").has("Eta"))
        val home = groups.getJSONArray("Home").getJSONObject(0)
        assertEquals(1, home.getInt("late"))
        assertEquals(6000, home.getInt("max_late_draw_us"))
        assertEquals(12000, home.getJSONObject("slowest_frame").getInt("total_us"))
        assertEquals(6000, home.getJSONObject("slowest_frame").getInt("draw_us"))
        home.put("widget", "private")
        groups.put("private", groups.getJSONArray("Home"))
        assertFalse(LauncherSession.read(data)!!.json().toString().contains("private"))
        capture.clear()
        capture.start(window.copy())
        capture.recordFrames(window, Area.Home, rates)
        assertFalse(capture.report()!!.sessions.single().json().has("frame_rates"))
    }

    @Test fun resumeNeverExtendsTimerAndClockCorrectionsCannotRestartAnExpiredSession() {
        val window = ProblemWindow(1_000_000L, 10_000L)
        val restored = ProblemWindow.read(window.json())!!
        assertEquals(300_000L, restored.remaining(1_000_000, 10_000))
        assertEquals(1L, restored.remaining(1_299_999, 309_999))
        assertEquals(0L, restored.remaining(1_300_000, 310_000))
        assertEquals(0L, restored.remaining(1_300_000, 12_500))
        assertEquals(0L, restored.remaining(1_005_000, 310_000))
        assertEquals(0L, restored.remaining(999_999, 12_000))
        assertEquals(0L, restored.remaining(1_100_000, 1_000))
        assertNull(ProblemWindow.read(JSONObject().put("started_at_ms", 100)))
        assertNull(ProblemWindow.read(window.json().put("duration_ms", 3600000)))
    }

    @Test fun stopPersistsTheReportWithoutTurningNormalRecordingOnOrLosingAPreviousSession() {
        val directory = temp.newFolder()
        val history = LauncherHistory(directory)
        val exact = LauncherBuffer().session(210, 37)
        history.enable(exact)
        val capture = ProblemCapture(directory, 211, 37)
        capture.start(ProblemWindow(1_000, 1_000))
        capture.record(requireNotNull(capture.window), LauncherEvent(110, Area.Eta, Signal.Request))
        capture.record(requireNotNull(capture.window), LauncherEvent(120, Area.Linux, Signal.Start))
        capture.save()
        val resumed = ProblemCapture(directory, 211, 37)
        resumed.load()
        assertTrue(resumed.window!!.remaining(2_000, 2_000) > 0)
        resumed.record(requireNotNull(resumed.window), LauncherEvent(500, Area.Owl, Signal.Ready))
        resumed.finish(3_000, 3_000)
        val closed = ProblemCapture(directory, 211, 37)
        closed.load()
        assertEquals(0L, closed.window!!.remaining(4_000, 4_000))
        val report = closed.report()!!
        assertEquals(2_000L, report.window.duration)
        val all = report.json(includeEta = true).toString()
        assertTrue("Request" in all && "Linux" in all && "Owl" in all)
        assertFalse("Request" in report.json(includeEta = false).toString())
        assertTrue(history.load())
        assertEquals(listOf(exact), history.previous)
        closed.clear()
        closed.load()
        assertNull(closed.report())
        assertTrue(history.load())
    }

    @Test fun previousCallbacksCannotWriteIntoAClosedOrReplacedRecording() {
        val root = temp.newFolder()
        val capture = ProblemCapture(root, 211, 37)
        val stamp = ProblemWindow(2_000, 2_000)
        val old = LauncherEvent(30, Area.Eta, Signal.Request)
        capture.start(stamp)
        capture.finish(3_000, 3_000)
        capture.record(stamp, old)
        assertTrue(capture.report()!!.sessions.single().events.isEmpty())
        capture.clear()
        capture.start(stamp.copy())
        capture.record(stamp, old)
        assertTrue(capture.report()!!.sessions.single().events.isEmpty())
        capture.clear()
        assertFalse(capture.directory.exists())
        assertNull(ProblemCapture(root, 211, 37).apply { load() }.report())
    }

    @Test fun aCrashPreservesOnlySanitizedEventsAndAnInvalidTimerCannotEnableRecording() {
        val root = temp.newFolder()
        val capture = ProblemCapture(root, 211, 37)
        val stamp = ProblemWindow(1_000, 1_000)
        capture.start(stamp)
        capture.record(stamp, LauncherEvent(20, Area.Home, Signal.Crash))
        capture.crash(IllegalStateException("private draft"))
        val recovered = ProblemCapture(root, 211, 37).apply { load() }
        val text = recovered.report()!!.json(includeEta = true).toString()
        assertTrue("Crash" in text)
        assertFalse("private draft" in text)
        capture.directory.resolve("window.json").writeText("broken")
        val invalid = ProblemCapture(root, 211, 37).apply { load() }
        assertNull(invalid.report())
        assertNull(invalid.window)
    }

    @Test fun failedStopWriteCannotReenableTheCaptureAfterRestart() {
        val root = temp.newFolder()
        val capture = ProblemCapture(root, 211, 37)
        capture.clear()
        capture.start(ProblemWindow(1_000, 1_000))
        check(capture.directory.resolve("pending").mkdir())
        assertThrows(java.io.IOException::class.java) { capture.finish(1_500, 1_500) }
        val reopened = ProblemCapture(root, 211, 37).apply { load() }
        assertNull(reopened.window)
    }
}
