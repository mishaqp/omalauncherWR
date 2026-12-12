package dev.omalauncher.eta

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaRunTraceTest {
    private val source = EtaToolClassification(EtaToolCategory.Docs, listOf("private file"))
    private val trace = EtaRunTrace(1000L)

    @Test fun overlappingToolsAndPromptsDoNotCountTheSameTimeTwice() {
        trace.dispatch(1020)
        trace.text(1040)
        trace.text(1090)
        trace.tool("shell", source, false, false, 1100)
        trace.tool("shell", source, false, false, 1120)
        trace.tool("other tool", source, false, false, 1130)
        trace.waiting(true, 1150)
        trace.waiting(false, 1180)
        trace.tool("other tool", source, true, false, 1200)
        trace.tool("shell", source, true, true, 1230)
        trace.text(1300)
        trace.text(1400)
        val snap = trace.finish(1500)
        assertEquals(2, snap.toolCount)
        assertEquals(1, snap.failedTools)
        assertEquals(20L, snap.setupMs)
        assertEquals(30L, snap.userMs)
        assertEquals(100L, snap.toolsMs)
        assertEquals(150L, snap.streamMs)
        assertEquals(200L, snap.unattributedMs)
        assertEquals(0, snap.repeatedReads)
        assertEquals(listOf(230L, 200L), snap.calls.map { it.endMs })
        assertEquals(listOf(100L, 130L), snap.calls.map { it.startMs })
    }

    @Test fun repeatedReadsUsePriorSuccessAndResetAfterWriting() {
        fun action(id: String, kind: EtaToolClassification, at: Long, error: Boolean = false) {
            trace.tool(id, kind, false, false, at)
            trace.tool(id, kind, true, error, at + 10)
            trace.tool(id, kind, true, error, at + 11)
        }
        action("failure", source, 1040, true)
        action("first", source, 1070)
        action("second", source, 1090)
        action("change", EtaToolClassification(EtaToolCategory.Write), 1110)
        action("third", source, 1130)
        val snap = trace.finish(1180)
        assertEquals(1, snap.repeatedReads)
        assertEquals(5, snap.toolCount)
        assertEquals(listOf(0, 0, 1, 0, 0), snap.calls.map { it.repeats })
    }

    @Test fun aLongGapBetweenDeltasDoesNotPretendToBeGeneration() {
        trace.dispatch(1000)
        trace.text(1100)
        trace.text(10100)
        trace.tool("secret", source, false, false, 10110)
        val snap = trace.finish(10400)
        assertEquals(0L, snap.streamMs)
        assertEquals(290L, snap.toolsMs)
        assertEquals(9110L, snap.unattributedMs)
        assertEquals(9000L, snap.longestGapMs)
        assertEquals(EtaTraceStatus.Interrupted, snap.calls.single().status)
    }

    @Test fun exportOnlyContainsAllowedFieldsEvenAfterRestoringFromDisk() {
        trace.tool("sensitive", source, true, false, 1010)
        val snap = trace.finish(1030)
        val data = snap.json()
        assertFalse(data.toString().contains("private"))
        assertFalse(data.toString().contains("sensitive"))
        assertNull(snap.calls.single().startMs)
        assertEquals(snap, EtaTraceSnapshot.decode(JSONObject(data.toString())))
        val first = data.getJSONArray("timeline").getJSONObject(0)
        first.put("cmd", "private").put("action", "private")
        assertFalse(EtaTraceSnapshot.decode(data)!!.json().toString().contains("private"))
    }

    @Test fun anUnclassifiedShellCommandHasAStableLabelWithoutDisclosingItsArguments() {
        trace.tool("private", EtaToolClassification(EtaToolCategory.Command), true, false, 1050)
        val snap = trace.finish(1100)
        val json = snap.json()
        val call = json.getJSONArray("timeline").getJSONObject(0)
        assertEquals("command", call.getString("action"))
        call.put("action", "unknown")
        assertEquals(snap, EtaTraceSnapshot.decode(json))
    }

    @Test fun keepTotalsEvenWhenEvictingOldEvents() {
        for (i in 1..900) trace.tool("id$i", source, true, false, 1000L + i)
        val snap = trace.finish(2000)
        assertEquals(900, snap.toolCount)
        assertEquals(899, snap.repeatedReads)
        assertEquals(ETA_TRACE_LIMIT, snap.calls.size)
        assertEquals(snap, EtaTraceSnapshot.decode(snap.json()))
    }
}
