package dev.omalauncher.widgets.runtime

import android.database.Cursor
import android.provider.CalendarContract.Instances
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneCalendarSummaryTest {
    private fun ms(instant: String) = Instant.parse(instant).toEpochMilli()
    private val zone = ZoneId.of("America/New_York")
    private val now = ms("2026-03-08T14:00:00Z")
    private val basic = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.ALL_DAY)

    private fun row(begin: Long, end: Long, allDay: Boolean = false, title: String? = null): Cursor {
        val columns = listOf<Any>(42L, begin, end, if (allDay) 1 else 0) + listOfNotNull(title)
        return Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
            when (method.name) {
                "getLong", "getInt", "getString" -> columns[args[0] as Int]
                else -> error(method.name)
            }
        } as Cursor
    }

    @Test fun privateSummaryNeitherRequestsNorReadsTheTitle() {
        val summary = PhoneCalendarSummary(true, now, zone)
        assertArrayEquals(basic, summary.projection)
        val event = summary.row(row(now, now + 1001))!!.third as Obj
        assertEquals(mapOf(
            "id" to Str("42-$now"), "start" to Num(now / 1000.0), "end" to Num((now + 1001) / 1000.0), "allDay" to Bool(false),
        ), event.fields)
    }

    @Test fun publicSummaryOnlyAddsTheTitle() {
        val summary = PhoneCalendarSummary(false, now, zone)
        assertArrayEquals(basic + Instances.TITLE, summary.projection)
        val event = summary.row(row(now - 1, now + 1, title = "Meeting"))!!.third as Obj
        assertEquals(setOf("id", "start", "end", "allDay", "title"), event.fields.keys)
        assertEquals(Str("Meeting"), event.fields["title"])
    }

    @Test fun springForwardKeepsLocalMidnightsAndOriginalUtcId() {
        val summary = PhoneCalendarSummary(true, now, zone)
        assertEquals(ms("2026-03-08T05:00:00Z"), summary.from)
        assertEquals(ms("2026-03-10T04:00:00Z"), summary.until)
        val begin = ms("2026-03-08T00:00:00Z")
        val event = summary.row(row(begin, ms("2026-03-09T00:00:00Z"), true))!!.third as Obj
        assertEquals(Str("42-$begin"), event.fields["id"])
        assertEquals(Num(summary.from / 1000.0), event.fields["start"])
        assertEquals(Num(ms("2026-03-09T04:00:00Z") / 1000.0), event.fields["end"])
        assertEquals(Bool(true), event.fields["allDay"])
    }

    @Test fun fallBackIncludesTheEntireSecondDayAndSkipsExpiredOrLaterRows() {
        val time = ms("2026-10-31T23:59:00Z")
        val summary = PhoneCalendarSummary(true, time, zone)
        assertEquals(ms("2026-10-31T04:00:00Z"), summary.from)
        assertEquals(ms("2026-11-02T05:00:00Z"), summary.until)
        assertNotNull(summary.row(row(summary.until - 1, summary.until + 1)))
        assertNull(summary.row(row(summary.until, summary.until + 1)))
        assertNull(summary.row(row(time - 100, time)))
        assertNull(summary.row(row(ms("2026-11-02T00:00:00Z"), ms("2026-11-03T00:00:00Z"), true)))
    }

    @Test fun allDayEventsInPositiveOffsetsExpireAtLocalMidnight() {
        val summary = PhoneCalendarSummary(true, now, ZoneId.of("Asia/Tokyo"))
        val begin = ms("2026-03-08T00:00:00Z")
        val end = ms("2026-03-09T00:00:00Z")
        assertNull(summary.row(row(ms("2026-03-07T00:00:00Z"), begin, true)))
        assertEquals(ms("2026-03-08T15:00:00Z"), summary.row(row(begin, end, true))!!.second)
    }
}
