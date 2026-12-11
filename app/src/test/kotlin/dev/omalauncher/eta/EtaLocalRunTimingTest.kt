package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EtaLocalRunTimingTest {
    @Test fun keepsTheFirstReadyAndTheFirstNonemptyReply() {
        val run = EtaLocalRunTiming()
        run.record(EtaLocalCodexEvent.Text(""), 1_100)
        assertNull(run.firstReply)
        run.record(EtaLocalCodexEvent.Ready("thread", qwenOpen = EtaQwenSessionOpen.Resume), 1_240)
        run.record(EtaLocalCodexEvent.Ready("thread", qwenOpen = EtaQwenSessionOpen.Load), 1_300)
        run.record(EtaLocalCodexEvent.Text("first"), 1_500)
        run.record(EtaLocalCodexEvent.Text("later"), 1_650)
        assertEquals(1_240L, run.readyAt)
        assertEquals(EtaQwenSessionOpen.Resume, run.qwenOpen)
        assertEquals(1_500L, run.firstReply)
    }

    @Test fun overlappingToolCallsAndRepeatedUpdatesCountOnce() {
        val run = EtaLocalRunTiming()
        run.record(tool("a"), 1_100)
        run.record(tool("b"), 1_200)
        run.record(tool("a"), 1_250)
        run.record(tool("a", completed = true), 1_400)
        run.record(tool("a", completed = true), 1_450)
        run.record(tool("b", completed = true), 1_600)
        run.record(tool("c"), 1_850)
        run.record(tool("c", completed = true), 1_950)
        assertEquals(600L, run.toolMillis(2_100))
    }

    @Test fun excludesTheTimeSpentWaitingForConfirmation() {
        val run = EtaLocalRunTiming()
        run.record(tool("a"), 1_000)
        run.waitingForUser(true, 1_200)
        run.record(tool("b"), 1_300)
        run.record(tool("a", completed = true), 1_500)
        assertEquals(200L, run.toolMillis(1_600))
        run.waitingForUser(false, 1_800)
        run.record(tool("b", completed = true), 1_900)
        assertEquals(300L, run.toolMillis(2_000))
    }

    @Test fun excludesRetriesAndDisregardsCompletionsWithoutAStart() {
        val run = EtaLocalRunTiming()
        run.record(EtaLocalCodexEvent.Activity("retry", "", false), 1_000)
        run.record(tool("unknown", completed = true), 1_200)
        assertNull(run.toolMillis(1_400))
        run.record(tool("started"), 1_500)
        run.finish(1_700)
        assertEquals(200L, run.toolMillis(2_000))
    }

    private fun tool(id: String, completed: Boolean = false) =
        EtaLocalCodexEvent.Activity("commandExecution", "", completed, toolId = id)
}
