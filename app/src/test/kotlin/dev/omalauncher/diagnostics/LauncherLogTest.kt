package dev.omalauncher.diagnostics

import java.io.IOException
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LauncherLogTest {
    @Test fun aCorruptOrPrivateFieldCanNeverEscapeTheNumericFormat() {
        val buffer = LauncherBuffer()
        buffer.record(LauncherEvent(21, Area.Owl, Signal.Load, duration = 8, value = 4))
        val session = buffer.session(210, 37)
        val raw = session.json().put("password", "private")
        val events = raw.getJSONArray("events")
        events.getJSONObject(0).put("path", "/private/file")
        events.put(JSONObject(events.getJSONObject(0).toString()).put("area", "private"))
        events.put(JSONObject(events.getJSONObject(0).toString()).put("event", "private"))
        events.put(JSONObject(events.getJSONObject(0).toString()).put("process_ms", -1))
        events.put(JSONObject().put("stack", "private"))
        val clean = checkNotNull(LauncherSession.read(raw))
        assertEquals(session, clean)
        assertFalse(clean.json().toString().contains("private"))
        assertNull(LauncherSession.read(raw.put("schema", 100)))
    }

    @Test fun eventsCannotGrowWithTheNumberOfWidgetsOrParallelTasks() {
        val pool = Executors.newFixedThreadPool(4)
        val buffer = LauncherBuffer()
        try {
            val writers = List(8) { thread ->
                pool.submit { repeat(1000) { buffer.record(LauncherEvent(it.toLong(), Area.Eta, Signal.Start, value = thread)) } }
            }
            writers.forEach { it.get() }
            val session = buffer.session(210, 37)
            assertEquals(SESSION_LIMIT, session.events.size)
            assertEquals(8000 - SESSION_LIMIT, session.dropped)
            assertEquals(session, LauncherSession.read(session.json()))
            buffer.clear()
            assertEquals(0, buffer.session(210, 37).events.size)
            assertEquals(SESSION_LIMIT, session.events.size)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun rotationSurvivesInvalidPreviousSessionsAndKeepsDistinctProcesses() {
        val source = JSONArray().put("private")
        for (code in 180..210) source.put(LauncherBuffer().session(code, 37).json())
        val sessions = launcherHistory(source.put(JSONObject().put("secret", "private")))
        assertEquals(HISTORY_LIMIT, sessions.size)
        assertEquals(210, sessions.last().build)
        assertFalse(sessions.any { "private" in it.json().toString() })
    }

    @Test fun errorsAreCategoriesOnlyAndCancellationIsSeparate() {
        assertEquals(Signal.IO, launcherProblem(IOException("file:///private")))
        assertEquals(Signal.Denied, launcherProblem(SecurityException("key")))
        assertEquals(Signal.Cancel, launcherProblem(java.util.concurrent.CancellationException("prompt")))
        assertEquals(Signal.Timeout, launcherProblem(java.net.SocketTimeoutException("https://private")))
        assertEquals(Signal.Network, launcherProblem(java.net.UnknownHostException("private")))
        assertEquals(Signal.InvalidState, launcherProblem(IllegalStateException("private")))
    }

    @Test fun faultsUseBoundedTypedCausesEvenForCyclesAndPrivateMessages() {
        val nested = RuntimeException("private", RuntimeException("private", java.net.SocketTimeoutException("private")))
        assertEquals(Signal.Timeout, launcherProblem(nested))
        val other = IllegalStateException("secret")
        val outer = RuntimeException("secret", other)
        other.initCause(outer)
        assertEquals("InvalidState", launcherProblem(outer).name)
        assertEquals("Missing", launcherProblem(java.io.FileNotFoundException("/private")).name)
        assertEquals("MemoryLimit", launcherProblem(OutOfMemoryError()).name)
        assertEquals("Linkage", launcherProblem(UnsatisfiedLinkError()).name)
        assertEquals("NullValue", launcherProblem(NullPointerException("secret")).name)
        assertEquals("IO", launcherProblem(IOException("private")).name)
    }

    @Test fun crashLocationsIdentifyMatchingCodeWithoutExportingAnyStackStrings() {
        val origin = IllegalArgumentException("private payload")
        origin.stackTrace = arrayOf(StackTraceElement("private.Class", "method", "/private/secret", 91))
        val error = RuntimeException("private wrapper", origin)
        error.stackTrace = Array(500) { StackTraceElement("Wrapper", "call", "secret", it) }
        origin.initCause(error)
        val clean = LauncherBuffer().session(210, 37).withCrashSites(error)
        assertEquals(8, clean.sites.size)
        assertEquals(CrashSite("private.Class#method".hashCode(), 91), clean.sites.first())
        val row = clean.json()
        assertFalse(row.toString().contains("private"))
        assertFalse(row.toString().contains("secret"))
        assertFalse(row.toString().contains("Wrapper"))
        row.getJSONArray("crash_sites").put(JSONObject().put("method_id", "private").put("line", 123))
        assertEquals(clean, LauncherSession.read(row))
        assertTrue(LauncherBuffer().session(210, 37).withCrashSites(OutOfMemoryError()).sites.isEmpty())
    }

    @Test fun persistedCrashLocationsRejectInjectedTextAndKeepLegacyHistoryReadable() {
        val legacy = LauncherSession(209, 37, 0, emptyList())
        assertFalse(legacy.json().has("crash_sites"))
        assertEquals(legacy, LauncherSession.read(legacy.json()))
        val data = JSONArray().put(JSONObject().put("method_id", "private").put("line", 7))
            .put(JSONObject().put("method_id", -5).put("line", "private"))
            .put(JSONObject().put("method_id", -5).put("line", -2).put("extra", "private"))
        val restored = checkNotNull(LauncherSession.read(legacy.json().put("crash_sites", data)))
        assertEquals(listOf(CrashSite(-5, -2)), restored.sites)
        assertFalse(restored.json().toString().contains("private"))
    }

    @Test fun longFramesReportTheExpensiveStagesWithoutPerFrameRecords() {
        val counts = FrameCounts()
        counts.add(13_000_000, 8_333_333, 1, inputNs = 4_000_000, layoutNs = 250, drawNs = 1_000_000, gpuNs = -1)
        counts.add(29_000_000, 11_111_111, 0, inputNs = 700_000, layoutNs = 5_000_000, drawNs = 9_000_000, gpuNs = 2_000_000)
        counts.add(-1, -1, 0, drawNs = 20_000_000)
        val totals = counts.snapshot()
        assertEquals(4, totals.inputMs)
        assertEquals(5, totals.layoutMs)
        assertEquals(9, totals.drawMs)
        assertEquals(2, totals.gpuMs)
    }

    @Test fun inputSummaryOnlyCountsFinishedGesturesAndNonNegativeLatency() {
        val counts = InputCounts()
        counts.record(true, 7)
        counts.record(false, -19)
        counts.record(false, 3)
        assertEquals(3, counts.gestures)
        assertEquals(1, counts.cancelled)
        assertEquals(7, counts.maxDelayMs)
    }

    @Test fun windowSummariesStayBoundedAfterRollingTheEventLogAndCanBeCleared() {
        val totals = CompletedFrames()
        val segment = FrameCounts.Totals(40, 2, 0, 1, 200, 1, 30, 120, null)
        repeat(1600) { totals.record(Area.Home, 90, segment) }
        totals.record(Area.Eta, 120, segment.copy(drawn = 60, gpuMs = 14))
        totals.record(Area.Home, 120, segment.copy(longestMs = 270, gpuMs = 0))
        val data = totals.json()
        assertEquals(2, data.length())
        val home = data.getJSONObject(0)
        assertEquals("Home", home.getString("area"))
        assertEquals(1601, home.getInt("segments"))
        assertEquals(64040L, home.getLong("drawn"))
        assertEquals(3202L, home.getLong("late"))
        assertEquals(1601L, home.getLong("missed_samples"))
        assertEquals(90, home.getInt("min_start_hz"))
        assertEquals(120, home.getInt("max_start_hz"))
        assertEquals(270, home.getInt("longest_ms"))
        assertEquals(0, home.getInt("max_gpu_ms"))
        assertEquals(14, data.getJSONObject(1).getInt("max_gpu_ms"))
        totals.clear()
        assertEquals(0, totals.json().length())
        assertEquals(2, data.length())
        totals.record(Area.Home, 90, segment)
        assertFalse(totals.json().getJSONObject(0).has("max_gpu_ms"))
    }

    @Test fun frameDeadlinesAreTakenFromTheDevice() {
        val frames = FrameCounts()
        frames.add(11_000_000, 16_666_667, 1)
        frames.add(11_000_000, 8_333_333, 2)
        frames.add(700_000_000, 11_111_111, 0)
        frames.add(-1, 0, 0)
        val totals = frames.snapshot()
        assertEquals(3, totals.drawn)
        assertEquals(2, totals.overBudget)
        assertEquals(1, totals.frozen)
        assertEquals(3, totals.missedSamples)
        assertEquals(700, totals.longestMs)
    }

    @Test fun refreshChangesUseTheAndroidDeadlineAndOnlyTimeLateFramesInEachRate() {
        val frames = FrameCounts()
        frames.refreshRate(89.99f)
        frames.add(10_000_000, 0, 0, drawNs = 9_000_000)
        frames.add(10_000_000, 9_000_000, 0, drawNs = 7_325_000)
        frames.refreshRate(120f)
        frames.add(10_000_000, 0, 0, layoutNs = 4_105_000, gpuNs = 5_000_000)
        frames.add(10_000_000, 10_000_000, 0, gpuNs = 8_000_000)
        frames.refreshRate(90f)
        frames.add(11_000_000, 0, 0)
        val segment = frames.snapshot()
        assertEquals(5, segment.drawn)
        assertEquals(2, segment.overBudget)
        val completed = CompletedFrames()
        repeat(2) { completed.record(Area.Home, 90, segment) }
        val rates = completed.json().getJSONObject(0).getJSONArray("by_refresh_hz")
        assertEquals(2, rates.length())
        val first = rates.getJSONObject(0)
        assertEquals(90, first.getInt("hz"))
        assertEquals(6, first.getInt("drawn"))
        assertEquals(2, first.getInt("late"))
        assertEquals(7325, first.getInt("max_late_draw_us"))
        assertFalse(first.has("max_late_gpu_us"))
        val second = rates.getJSONObject(1)
        assertEquals(120, second.getInt("hz"))
        assertEquals(4, second.getInt("drawn"))
        assertEquals(2, second.getInt("late"))
        assertEquals(4105, second.getInt("max_late_layout_us"))
        assertEquals(5000, second.getInt("max_late_gpu_us"))
    }

    @Test fun uncommonDisplayModesStayBoundedWithoutDroppingFramesOrChangingSnapshots() {
        val completed = CompletedFrames()
        val frames = FrameCounts()
        for (rate in 1..300) {
            frames.refreshRate(rate.toFloat())
            frames.add(7_000_000, 8_000_000, 0)
        }
        val first = frames.snapshot()
        frames.add(9_000_000, 8_000_000, 0)
        completed.record(Area.Home, 1, first)
        val rates = completed.json().getJSONObject(0).getJSONArray("by_refresh_hz")
        assertTrue(rates.length() <= 9)
        val modes = (0 until rates.length()).map { rates.getJSONObject(it).getInt("hz") }
        assertTrue(modes.containsAll(listOf(60, 90, 120)))
        assertEquals(300, (0 until rates.length()).sumOf { rates.getJSONObject(it).getInt("drawn") })
        assertEquals(0, (0 until rates.length()).sumOf { rates.getJSONObject(it).getInt("late") })
    }

    @Test fun slowestFrameKeepsItsOwnStagesWhenOtherFramesSetTheIndividualPeaks() {
        val totals = CompletedFrames()
        val first = FrameCounts()
        first.refreshRate(120f)
        first.add(25_000_000, 8_333_333, 0, layoutNs = 22_000_000, gpuNs = 5_000_000)
        totals.record(Area.Home, 120, first.snapshot())
        val second = FrameCounts()
        second.refreshRate(120f)
        second.add(42_000_000, 8_333_333, 0, inputNs = 500_000, layoutNs = 4_000_000, drawNs = 17_000_000)
        second.add(34_000_000, 8_333_333, 0, drawNs = 28_000_000, gpuNs = 3_000_000)
        totals.record(Area.Home, 120, second.snapshot())
        val rate = totals.json().getJSONObject(0).getJSONArray("by_refresh_hz").getJSONObject(0)
        assertEquals(22000, rate.getInt("max_late_layout_us"))
        assertEquals(28000, rate.getInt("max_late_draw_us"))
        val slowest = rate.getJSONObject("slowest_frame")
        assertEquals(42000, slowest.getInt("total_us"))
        assertEquals(500, slowest.getInt("input_us"))
        assertEquals(4000, slowest.getInt("layout_us"))
        assertEquals(17000, slowest.getInt("draw_us"))
        assertFalse(slowest.has("gpu_us"))
    }

    @Test fun crashBeforeTheFirstSaveAndLateWritesCannotLoseTheLastSession() {
        val dir = java.nio.file.Files.createTempDirectory("oml-crash").toFile()
        try {
            val saved = LauncherSession(209, 37, 0, listOf(LauncherEvent(1, Area.App, Signal.Start)))
            val fresh = saved.copy(build = 210)
            val crash = fresh.copy(events = listOf(LauncherEvent(2, Area.App, Signal.Crash)))
            LauncherHistory(dir).enable(saved)
            val restart = LauncherHistory(dir)
            assertTrue(restart.load())
            restart.crash(crash)
            restart.write(fresh)
            val recovered = LauncherHistory(dir)
            assertTrue(recovered.load())
            assertEquals(listOf(saved, crash), recovered.previous)
            recovered.write(fresh)
            val reopened = LauncherHistory(dir)
            assertTrue(reopened.load())
            assertEquals(listOf(saved, crash, fresh), reopened.previous)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun disabledStorageIsEmptyAndASavedCrashReplacesItsLastCheckpoint() {
        val dir = java.nio.file.Files.createTempDirectory("oml-diagnostics").toFile()
        try {
            val history = LauncherHistory(dir)
            val buffer = LauncherBuffer()
            buffer.record(LauncherEvent(5, Area.App, Signal.Start))
            val first = buffer.session(210, 37)
            assertFalse(history.load())
            history.write(first)
            assertTrue(dir.listFiles().isNullOrEmpty())
            history.enable(first)
            buffer.record(LauncherEvent(500, Area.App, Signal.Crash))
            history.crash(buffer.session(210, 37))
            val next = LauncherHistory(dir)
            assertTrue(next.load())
            assertEquals(1, next.previous.size)
            assertEquals(Signal.Crash, next.previous.single().events.last().signal)
            next.write(first)
            val restart = LauncherHistory(dir)
            assertTrue(restart.load())
            assertEquals(2, restart.previous.size)
            restart.disable()
            assertFalse(LauncherHistory(dir).load())
            assertTrue(dir.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun aDisabledReporterCannotRepublishAnOldCrashAfterReEnabling() {
        val dir = java.nio.file.Files.createTempDirectory("oml-logs").toFile()
        val history = LauncherHistory(dir)
        val saved = LauncherSession(209, 37, 0, listOf(LauncherEvent(1, Area.App, Signal.Start)))
        val fresh = saved.copy(build = 210)
        val stale = saved.copy(events = object : AbstractList<LauncherEvent>() {
            override val size = 1
            override fun get(index: Int): LauncherEvent {
                history.disable()
                history.enable(fresh)
                return LauncherEvent(2, Area.App, Signal.Crash)
            }
        })
        try {
            history.enable(saved)
            history.crash(stale)
            val next = LauncherHistory(dir)
            assertTrue(next.load())
            assertEquals(listOf(fresh), next.previous)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun aCrashWithoutAnEnabledJournalIsDiscardedEvenIfRecordingIsReEnabled() {
        val dir = java.nio.file.Files.createTempDirectory("oml-orphan").toFile()
        try {
            val sample = LauncherSession(209, 37, 0, listOf(LauncherEvent(0, Area.App, Signal.Crash)))
            dir.resolve("oml-diagnostics-crash.json").writeText(JSONArray(listOf(sample.json())).toString())
            val next = LauncherHistory(dir)
            assertFalse(next.load())
            val restarted = sample.copy(build = 210)
            next.enable(restarted)
            val fresh = LauncherHistory(dir)
            assertTrue(fresh.load())
            assertEquals(listOf(restarted), fresh.previous)
        } finally {
            dir.deleteRecursively()
        }
    }
}
