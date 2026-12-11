package dev.omalauncher.eta

import dev.omalauncher.R
import org.junit.Assert.assertEquals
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

    @Test fun activeToolOverridesThePlanAndTheVisibleReply() {
        val run = imageRun.copy(phase = EtaPhase.FirstText, firstReply = 2)
        assertEquals(EtaLiveWorkStatus.Tool(tool),
            etaLiveWorkStatus(plan, run, listOf(tool), waitingForUser = false, hasVisibleText = true))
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
}
