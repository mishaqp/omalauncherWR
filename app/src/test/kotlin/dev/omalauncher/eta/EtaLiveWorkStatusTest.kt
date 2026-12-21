package dev.omalauncher.eta

import dev.omalauncher.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaLiveWorkStatusTest {
    private val plan = EtaTurnPlan(listOf(EtaPlanStep("Run tests", EtaPlanStatus.Active)))
    private val tool = EtaToolCard("commandExecution", EtaToolStatus.Running)
    private val imageRun = EtaRunTelemetry(began = 1, image = EtaImageDelivery.Sent)

    @Test fun waitingForUserHasPriorityOverToolPlanAndStreaming() {
        val run = imageRun.copy(firstReply = 2, phase = EtaPhase.FirstText)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_chat_status_wait),
            etaLiveWorkStatus(plan, run, listOf(tool), waitingForUser = true, hasVisibleText = true))
    }

    @Test fun offlineStatusOverridesPreviousRetriesButRespectsUserPause() {
        val run = imageRun.copy(waitingForNetwork = true, apiRetry = 2, retryAt = 50)
        fun status(phase: EtaControlPhase) = etaLiveWorkStatus(plan, run, emptyList(), false, false, controlPhase = phase)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_api_network_waiting), status(EtaControlPhase.Active))
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_control_paused), status(EtaControlPhase.Paused))
    }

    @Test fun checkingForASavedReplyNeverSuggestsThatTheTaskIsBeingRepeated() {
        val timing = EtaLocalRunTiming(EtaCodexProgress())
        timing.record(EtaLocalCodexEvent.TurnAccepted, 10)
        timing.record(EtaLocalCodexEvent.CheckingReply(EtaCodexFailureCode.ReadFailed), 15)
        val run = EtaRunTelemetry(began = 1, codex = timing.codex)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_checking_reply),
            etaLiveWorkStatus(plan, run, listOf(tool), waitingForUser = false, hasVisibleText = true))
        assertEquals(0, timing.retryCount)
        timing.finish(30)
        assertEquals(false, timing.codex?.checkingReply)
        assertEquals(EtaCodexReplyCheck.Interrupted, timing.codex?.replyCheck)
    }

    @Test fun activeToolOverridesThePlanAndTheVisibleReply() {
        val run = imageRun.copy(phase = EtaPhase.FirstText, firstReply = 2)
        assertEquals(EtaLiveWorkStatus.Tool(tool),
            etaLiveWorkStatus(plan, run, listOf(tool), waitingForUser = false, hasVisibleText = true))
    }

    @Test fun aPausedTurnNeverReportsAnOldPlanStepOrProviderRetryAsCurrentWork() {
        val retry = imageRun.copy(apiRetry = 3)
        for ((control, resource) in listOf(
            EtaControlPhase.Paused to R.string.eta_control_paused,
            EtaControlPhase.Manual to R.string.eta_control_manual,
            EtaControlPhase.TakingOver to R.string.eta_control_finishing,
            EtaControlPhase.Pausing to R.string.eta_control_finishing,
        )) {
            for (run in listOf(imageRun, retry)) {
                assertEquals(EtaLiveWorkStatus.Label(resource),
                    etaLiveWorkStatus(plan, run, emptyList(), false, false, controlPhase = control))
            }
        }
        assertEquals(EtaLiveWorkStatus.Step("Run tests"),
            etaLiveWorkStatus(plan, imageRun, emptyList(), false, false, controlPhase = EtaControlPhase.Active))
    }

    @Test fun activePlanStepIsShownWhileTheAgentIsWorking() {
        assertEquals(EtaLiveWorkStatus.Step("Run tests"),
            etaLiveWorkStatus(plan, imageRun, emptyList(), waitingForUser = false, hasVisibleText = false))
    }

    @Test fun imageDeliveryWaitIsReplacedByLiveReply() {
        val waiting = etaLiveWorkStatus(null, imageRun, emptyList(), waitingForUser = false, hasVisibleText = false)
        val replying = etaLiveWorkStatus(plan, imageRun.copy(phase = EtaPhase.FirstText), emptyList(),
            waitingForUser = false, hasVisibleText = true)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_chat_image_sent_wait), waiting)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_chat_model_replying), replying)
    }

    @Test fun pastReplyDoesNotLookLikeCurrentStreamingOrImageWaitAfterATool() {
        val completed = tool.copy(status = EtaToolStatus.Done)
        val working = EtaLiveWorkStatus.Label(R.string.eta_chat_status_running)
        for (phase in listOf(EtaPhase.Tools, EtaPhase.Requesting)) {
            val run = imageRun.copy(phase = phase, firstReply = 2)
            assertEquals(working, etaLiveWorkStatus(null, run, listOf(completed), waitingForUser = false, hasVisibleText = true))
            assertEquals(working, etaLiveWorkStatus(null, run, listOf(completed), waitingForUser = false, hasVisibleText = false))
        }
    }

    @Test fun reconnectingIsVisibleOnlyUntilThisRequestProducesWork() {
        val retry = EtaEvent.Progress(4, EtaPhase.Requesting, retry = EtaDiagnosticsIssue.StreamInterrupted)
        val reconnecting = imageRun.progress(retry, 2).progress(retry, 3)
        val label = etaLiveWorkStatus(plan, reconnecting, emptyList(), false, false)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_network_retry, 2), label)
        val active = reconnecting.progress(EtaEvent.Progress(4, EtaPhase.Tools), 4)
        assertEquals(0, active.apiRetry)
        assertEquals(2, active.retryCount)
        val next = active.progress(EtaEvent.Progress(5, EtaPhase.Requesting), 5).progress(retry.copy(round = 5), 6)
        assertEquals(1, next.apiRetry)
        assertEquals(3, next.retryCount)
        val response = next.progress(EtaEvent.Progress(5, EtaPhase.FirstText), 7)
        assertEquals(0, response.apiRetry)
        assertEquals(7L, response.firstReply)
    }

    @Test fun showsOnlyARealRetryDeadlineAndNeverWrapsToANegativeCountdown() {
        val event = EtaEvent.Progress(2, EtaPhase.Requesting, retry = EtaDiagnosticsIssue.Network, retryDelayMs = 2100)
        val waiting = imageRun.progress(event, 10)
        assertEquals(2110L, waiting.retryAt)
        assertEquals(3L, etaSecondsUntil(2110, 10))
        assertEquals(1L, etaSecondsUntil(2110, 2109))
        assertEquals(0L, etaSecondsUntil(2110, 2111))
        assertNull(waiting.progress(EtaEvent.Progress(2, EtaPhase.FirstText), 2111).retryAt)
        assertEquals(Long.MAX_VALUE, imageRun.progress(event.copy(retryDelayMs = Long.MAX_VALUE), 10).retryAt)
        assertTrue(etaSecondsUntil(Long.MAX_VALUE, 10) > 0)
    }

    @Test fun codexShowsItsActualStartupDeliveryAndModelWaitStages() {
        val starting = EtaRunTelemetry(began = 1, codex = EtaCodexProgress())
        val sending = starting.copy(agentReady = 2)
        val accepted = sending.copy(turnAccepted = 3)
        val thinking = accepted.copy(codex = EtaCodexProgress(firstModelActivity = 4))
        fun status(run: EtaRunTelemetry) = etaLiveWorkStatus(null, run, emptyList(), waitingForUser = false, hasVisibleText = false)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_starting), status(starting))
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_sending), status(sending))
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_waiting_for_model), status(accepted))
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_chat_status_running), status(thinking))
    }

    @Test fun codexNetworkRetryOverridesOldTextWithTheObservedAttemptCount() {
        val run = EtaRunTelemetry(began = 1, agentReady = 2, turnAccepted = 3, firstReply = 4,
            retryCount = 3, retryIssue = EtaDiagnosticsIssue.Network, codex = EtaCodexProgress(retrying = true))
        val retry = etaLiveWorkStatus(plan, run, emptyList(), waitingForUser = false, hasVisibleText = true)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_network_retry, 3), retry)
        val overloaded = etaLiveWorkStatus(plan, run.copy(retryIssue = EtaDiagnosticsIssue.ProviderUnavailable), emptyList(),
            waitingForUser = false, hasVisibleText = true)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_request_retry, 3), overloaded)
    }
}
