package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EtaLocalRunTimingTest {
    @Test fun keepsTheFirstReadyAndTheFirstVisibleReply() {
        val run = EtaLocalRunTiming()
        run.record(EtaLocalCodexEvent.Text(""), 1_100)
        run.record(EtaLocalCodexEvent.Text(" \n\t"), 1_120)
        assertNull(run.firstReply)
        run.record(EtaLocalCodexEvent.Ready("thread", qwenOpen = EtaQwenSessionOpen.Resume), 1_240)
        run.record(EtaLocalCodexEvent.Ready("thread", qwenOpen = EtaQwenSessionOpen.Load), 1_300)
        run.record(EtaLocalCodexEvent.Text("first"), 1_500)
        run.record(EtaLocalCodexEvent.Text("later"), 1_650)
        assertEquals(1_240L, run.readyAt)
        assertEquals(EtaQwenSessionOpen.Resume, run.qwenOpen)
        assertEquals(1_500L, run.firstReply)
    }

    @Test fun startupRetryDoesNotTurnLaterFailuresIntoNetworkInterruptions() {
        val run = EtaLocalRunTiming(EtaCodexProgress())
        run.record(EtaLocalCodexEvent.CodexOpening(EtaCodexSessionOpen.Prewarmed), 10)
        run.record(EtaLocalCodexEvent.TurnRetry(EtaDiagnosticsIssue.Network), 20)
        run.record(EtaLocalCodexEvent.CodexOpening(EtaCodexSessionOpen.ColdResume), 30)
        run.record(EtaLocalCodexEvent.Ready("thread"), 40)
        assertEquals(EtaCodexSessionOpen.ColdResume, run.codex?.open)
        assertEquals(false, run.codex?.retrying)
        run.record(EtaLocalCodexEvent.TurnAccepted, 50)
        run.record(EtaLocalCodexEvent.Failed("turn_failed"), 60)
        assertEquals(false, run.acceptedNetworkInterruption)
        assertEquals(1, run.retryCount)
    }

    @Test fun aTerminalReplyCountsWhenNoVisibleDeltaArrived() {
        val run = EtaLocalRunTiming(EtaCodexProgress())
        run.record(EtaLocalCodexEvent.Text(" "), 1_100)
        run.record(EtaLocalCodexEvent.Done("Rewritten answer"), 1_200)
        assertEquals(1_200L, run.firstReply)
        assertEquals(1_200L, run.codex?.firstModelActivity)

        val limited = EtaLocalRunTiming()
        limited.record(EtaLocalCodexEvent.Limited("max_tokens", "Partial"), 1_250)
        assertEquals(1_250L, limited.firstReply)

        val blank = EtaLocalRunTiming()
        blank.record(EtaLocalCodexEvent.Done(" \n"), 1_300)
        assertNull(blank.firstReply)

        val streamed = EtaLocalRunTiming()
        streamed.record(EtaLocalCodexEvent.Text("First"), 1_400)
        streamed.record(EtaLocalCodexEvent.Done("First and second"), 1_500)
        assertEquals(1_400L, streamed.firstReply)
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
        assertEquals(600L, run.toolActivity?.millisAt(2_100))
    }

    @Test fun excludesTheTimeSpentWaitingForConfirmation() {
        val run = EtaLocalRunTiming()
        run.record(tool("a"), 1_000)
        run.waitingForUser(true, 1_200)
        run.record(tool("b"), 1_300)
        run.record(tool("a", completed = true), 1_500)
        assertEquals(200L, run.toolActivity?.millisAt(1_600))
        run.waitingForUser(false, 1_800)
        run.record(tool("b", completed = true), 1_900)
        assertEquals(300L, run.toolActivity?.millisAt(2_000))
    }

    @Test fun aPublishedReportTicksWithoutAnotherEventAndFreezesWhileWaitingOrFinished() {
        val run = EtaLocalRunTiming()
        run.record(tool("a"), 1_100)
        val active = EtaRunTelemetry(began = 1_000, toolActivity = run.toolActivity)
        assertEquals(0L, active.toolActivity?.millisAt(1_000))
        assertEquals(900L, active.toolActivity?.millisAt(2_000))
        run.waitingForUser(true, 2_500)
        val paused = active.copy(toolActivity = run.toolActivity)
        assertEquals(1_400L, paused.toolActivity?.millisAt(3_900))
        run.waitingForUser(false, 4_000)
        val resumed = paused.copy(toolActivity = run.toolActivity)
        assertEquals(1_700L, resumed.toolActivity?.millisAt(4_300))
        run.finish(4_500)
        val finished = resumed.copy(toolActivity = run.toolActivity)
        assertEquals(1_900L, finished.toolActivity?.millisAt(6_000))
        assertEquals(1_400L, paused.toolActivity?.millisAt(6_000))
    }

    @Test fun excludesRetriesAndDisregardsCompletionsWithoutAStart() {
        val run = EtaLocalRunTiming()
        run.record(EtaLocalCodexEvent.TurnRetry(null), 1_000)
        run.record(tool("unknown", completed = true), 1_200)
        assertNull(run.toolActivity)
        run.record(tool("started"), 1_500)
        run.finish(1_700)
        assertEquals(200L, run.toolActivity?.millisAt(2_000))
    }

    @Test fun codexSubmissionAndAcceptanceHaveSeparateFirstTimestamps() {
        val run = EtaLocalRunTiming()
        run.record(EtaLocalCodexEvent.Ready("thread"), 1_050)
        assertNull(run.turnSent)
        assertNull(run.turnAccepted)
        run.record(EtaLocalCodexEvent.TurnSent, 1_100)
        run.record(EtaLocalCodexEvent.TurnSent, 1_101)
        run.record(EtaLocalCodexEvent.TurnAccepted, 1_120)
        run.record(EtaLocalCodexEvent.TurnAccepted, 1_121)
        run.record(EtaLocalCodexEvent.TurnRetry(null), 1_500)
        run.record(EtaLocalCodexEvent.TurnRetry(EtaDiagnosticsIssue.Network), 1_600)
        run.record(EtaLocalCodexEvent.Text("first"), 1_700)
        run.finish(1_800)
        run.record(EtaLocalCodexEvent.TurnRetry(EtaDiagnosticsIssue.ProviderUnavailable), 1_900)
        assertEquals(1_100L, run.turnSent)
        assertEquals(1_120L, run.turnAccepted)
        assertEquals(1_700L, run.firstReply)
        assertEquals(2, run.retryCount)
        assertEquals(EtaDiagnosticsIssue.Network, run.retryIssue)
    }

    @Test fun codexRetryClearsOnModelActivityAndFirstTextKeepsItsOwnTime() {
        val run = EtaLocalRunTiming(EtaCodexProgress())
        val reason = EtaCodexConnectionError(EtaCodexConnectionCode.StreamConnectionFailed, null)
        run.record(EtaLocalCodexEvent.CodexOpening(EtaCodexSessionOpen.ReusedThread), 10)
        run.record(EtaLocalCodexEvent.TurnAccepted, 20)
        assertNull(run.codex?.firstModelActivity)
        run.record(EtaLocalCodexEvent.TurnRetry(EtaDiagnosticsIssue.Network, reason), 30)
        assertEquals(true, run.codex?.retrying)
        run.record(EtaLocalCodexEvent.ModelActivity, 40)
        assertEquals(40L, run.codex?.firstModelActivity)
        assertEquals(false, run.codex?.retrying)
        assertNull(run.firstReply)
        run.record(EtaLocalCodexEvent.Text("First visible reply"), 50)
        run.record(EtaLocalCodexEvent.TurnRetry(EtaDiagnosticsIssue.Network, reason), 60)
        run.record(EtaLocalCodexEvent.Text("More text"), 70)
        assertEquals(false, run.codex?.retrying)
        assertEquals(40L, run.codex?.firstModelActivity)
        assertEquals(50L, run.firstReply)
        assertEquals(2, run.retryCount)
        assertEquals(reason, run.codex?.lastRetryConnection)
        assertEquals(EtaCodexSessionOpen.ReusedThread, run.codex?.open)
    }

    @Test fun anAcceptedCodexTurnPausesForANetworkFailureOrExhaustedNetworkRetries() {
        val network = EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.Network)
        val generic = EtaLocalCodexEvent.Failed("turn_failed")
        val retry = EtaLocalCodexEvent.TurnRetry(EtaDiagnosticsIssue.Network)
        assertEquals(true, codexInterruption(network))
        assertEquals(true, codexInterruption(retry, retry, generic))
        assertEquals(false, codexInterruption(retry, EtaLocalCodexEvent.TurnAccepted, generic))
        assertEquals(true, codexInterruption(retry, EtaLocalCodexEvent.TurnAccepted, retry, generic))
        assertEquals(false, codexInterruption(EtaLocalCodexEvent.TurnSent, network, accepted = false))
        assertEquals(false, codexInterruption(generic))
        assertEquals(false, codexInterruption(retry, EtaLocalCodexEvent.ModelActivity, generic))
        assertEquals(false, codexInterruption(retry, EtaLocalCodexEvent.Approval("permission", "fileChange", "Update the widget"), generic))
        assertEquals(false, codexInterruption(retry, EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.RateLimit)))
        assertEquals(false, codexInterruption(retry, EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.Authentication)))
        assertEquals(false, codexInterruption(retry, EtaLocalCodexEvent.TurnRetry(EtaDiagnosticsIssue.ProviderUnavailable), generic))
        assertEquals(false, codexInterruption(retry, EtaLocalCodexEvent.Done("Finished"), generic))
    }

    private fun codexInterruption(vararg events: EtaLocalCodexEvent, accepted: Boolean = true): Boolean {
        val ran = EtaLocalRunTiming(EtaCodexProgress())
        if (accepted) ran.record(EtaLocalCodexEvent.TurnAccepted, 100)
        events.forEachIndexed { index, event -> ran.record(event, 200L + index) }
        ran.finish(500)
        return ran.acceptedNetworkInterruption
    }

    private fun tool(id: String, completed: Boolean = false) =
        EtaLocalCodexEvent.Activity("commandExecution", "", completed, toolId = id)
}
