package dev.omalauncher.ui.home

import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NowSourcesTest {
    private val row = Obj(mapOf(
        "id" to Str("42-1001"), "start" to Num(1.001), "end" to Num(5.125), "allDay" to Bool(false),
        "title" to Str(" Meeting "), "location" to Str("Home address"), "calendar" to Str("Family"),
    ))
    private fun change(key: String, value: Value) = Obj(row.fields + (key to value))
    private fun calendar(vararg rows: Value, granted: Boolean = true) =
        Obj(mapOf("granted" to Bool(granted), "events" to Lst(rows.toList())))

    @Test fun hiddenTitlesAndOtherPrivateFieldsNeverReachTheSummary() = runBlocking {
        val events = flowOf(calendar(row), calendar(change("title", Str("Renamed"))), calendar(change("location", Str("Work"))))
        val hidden = NowEvent("42-1001", 1_001L, 5_125L, false, null)
        assertEquals(listOf(listOf(hidden)), events.nowEventUpdates(privateTitles = true).toList())
        assertEquals(listOf(hidden.copy(title = "Meeting")), events.nowEventUpdates(privateTitles = false).first())
        val empty = flowOf(calendar(change("title", Str("  "))))
        assertNull(empty.nowEventUpdates(false).first().single().title)
    }

    @Test fun malformedRowsAreSkippedAndRevocationClearsTheLastResult() = runBlocking {
        val mixed = calendar(
            Null, row, change("id", Str("")), change("id", Str("not-an-instance")),
            change("start", Num(Double.NaN)), change("start", Num(-1.0)), change("start", Num(5.125)),
            change("end", Num(Double.POSITIVE_INFINITY)), change("end", Num(Double.MAX_VALUE)),
            change("end", Num(0.5)), change("allDay", Str("false")),
        )
        val updates = flowOf(mixed, calendar(row, granted = false), Null).nowEventUpdates(false).toList()
        assertEquals(listOf(1, 0), updates.map { it.size })
        assertEquals("42-1001", updates.first().single().id)
    }

    @Test fun subscriptionsAreColdAndCancelWithTheCollector() = runBlocking {
        var active = 0
        val updates = flow<Value> {
            active++
            try {
                emit(calendar(row))
                throw SecurityException()
            } finally {
                active--
            }
        }.nowEventUpdates(false)
        assertEquals(0, active)
        assertEquals(1, updates.first().size)
        assertEquals(0, active)
        assertEquals(listOf(1, 0), updates.toList().map { it.size })
        assertEquals(0, active)
        val stopped = flow<Value> { throw CancellationException() }.nowEventUpdates(true)
        assertTrue(runCatching { stopped.first() }.exceptionOrNull() is CancellationException)
    }

    @Test fun currentThenNearestTimedEventWinsOverAnAllDayEvent() {
        val today = NowEvent("day", 0, 40_000, true, null)
        val active = NowEvent("active", 100, 200, false, null)
        val later = NowEvent("later", 250, 300, false, null)
        val next = NowEvent("next", 400, 900, false, null)
        val events = listOf(today, next, later, active)
        assertEquals(active, nextNowEvent(events, 100))
        assertEquals(later, nextNowEvent(events, 200))
        assertEquals(next, nextNowEvent(events, 300))
        assertEquals(today, nextNowEvent(events, 900))
        assertNull(nextNowEvent(events, 40_000))
    }

    @Test fun windowIsHalfOpenAndInvalidIntervalsNeverWin() {
        val start = 1_000L + 86_400_000L
        val tomorrow = NowEvent("a", start, start + 1_000L, false, null)
        val bad = tomorrow.copy(endMs = start)
        assertNull(nextNowEvent(listOf(tomorrow, bad), 1_000L))
        assertEquals(tomorrow, nextNowEvent(listOf(bad, tomorrow), 1_001L))
        val far = tomorrow.copy(startMs = Long.MAX_VALUE - 3, endMs = Long.MAX_VALUE)
        assertEquals(far, nextNowEvent(listOf(far), Long.MAX_VALUE - 10))
    }

    @Test fun alarmSecondsBecomeMillisecondsAndStaleOrMalformedAlarmsDisappear() {
        fun alarm(time: Value, set: Boolean = true) = Obj(mapOf("set" to Bool(set), "time" to time))
        assertEquals(5_000L, nowAlarmTime(alarm(Num(5.0)), 4_999L))
        assertNull(nowAlarmTime(alarm(Num(5.0)), 5_000L))
        assertNull(nowAlarmTime(alarm(Num(5.0), false), 0L))
        assertNull(nowAlarmTime(alarm(Null), 0L))
        assertNull(nowAlarmTime(alarm(Num(Double.NaN)), 0L))
    }

    @Test fun batteryRespectingTheReportedScaleDoesNotOverflow() {
        assertEquals(0, nowBatteryLevel(0, 100))
        assertEquals(42, nowBatteryLevel(84, 200))
        assertEquals(92, nowBatteryLevel(92, 0))
        assertEquals(100, nowBatteryLevel(Int.MAX_VALUE, Int.MAX_VALUE))
        assertNull(nowBatteryLevel(-1, 100))
        assertNull(nowBatteryLevel(101, 100))
    }
}
