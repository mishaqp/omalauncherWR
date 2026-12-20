package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaTurnPlanTest {
    private val request = EtaMessage("user", "Change the widget")
    private val clarification = EtaMessage("user", "Only change the color", liveClarification = true)
    private val reply = EtaMessage("assistant", "Changed the color")
    private val read = EtaPlanStep("Read the widget", EtaPlanStatus.Done)
    private val change = EtaPlanStep("Change the color", EtaPlanStatus.Active)
    private val verify = EtaPlanStep("Run tests", EtaPlanStatus.Pending)
    private val live = EtaTurnPlan(listOf(read, change, verify))

    @Test fun successKeepsUnverifiedStepsPendingAndAppearsUnderTheRequest() {
        val messages = listOf(request, clarification, reply)
        val updated = live.copy(steps = listOf(read, change.copy(status = EtaPlanStatus.Done), verify), outcome = EtaRunOutcome.Completed)
        val history = placeEtaTurnPlan(messages, 0, updated)
        val display = etaDisplayHistory(history)
        assertEquals(updated, display[0].turnPlan)
        assertEquals(EtaPlanStatus.Pending, display[0].turnPlan?.steps?.last()?.status)
        assertNull(display[1].turnPlan)
        assertNull(display[2].turnPlan)
        assertSame(messages, placeEtaTurnPlan(messages, 1, updated))
    }

    @Test fun failurePreservesTheLastActiveStepAndDoesNotAdvanceThePlan() {
        val failed = placeEtaTurnPlan(listOf(request), 0, live.copy(outcome = EtaRunOutcome.Failed)).single().turnPlan
        assertEquals(EtaRunOutcome.Failed, failed?.outcome)
        assertEquals(listOf(read, change, verify), failed?.steps)
        assertEquals(change, failed?.steps?.single { it.status == EtaPlanStatus.Active })
    }

    @Test fun stopPersistsTheLastReportedProgressWithoutRunningOrCompletingAnythingElse() {
        val stopped = live.copy(outcome = EtaRunOutcome.Stopped)
        val snapshot = placeEtaTurnPlan(listOf(request), 0, stopped).single().turnPlan
        val restored = decodeEtaTurnPlan(snapshot?.archiveJson())
        assertEquals(stopped, restored)
        assertEquals(EtaRunOutcome.Stopped, restored?.outcome)
        assertEquals(listOf(read, change, verify), restored?.steps)
        assertNull(live.archiveJson())
    }

    @Test fun plainRepliesNeverInheritAnEarlierPlanAndExplicitEmptyUpdatesCanClearTheCard() {
        val first = request.copy(turnPlan = live.copy(outcome = EtaRunOutcome.Completed))
        val second = EtaMessage("user", "Hello")
        val both = listOf(first, reply, second)
        assertSame(both, placeEtaTurnPlan(both, 2, null))
        val planThenClear = placeEtaTurnPlan(placeEtaTurnPlan(both, 2, live), 2, null)
        assertEquals(both, planThenClear)
        assertNull(etaDisplayHistory(planThenClear).last().turnPlan)
    }

    @Test fun revisionsSendNumberedPendingStepsAndNeverRepeatActiveOrCompletedActions() {
        val edited = requireNotNull(live.replacePending(listOf("Read status only", "Report \"done\"")))
        assertEquals("Next steps\n1. Read status only\n2. Report \"done\"", edited.revisionText("Next steps", "No more steps"))
        assertEquals("No more steps", live.replacePending(emptyList())?.revisionText("Next steps", "No more steps"))
        val onlyPending = EtaTurnPlan(listOf(verify))
        val cleared = requireNotNull(onlyPending.replacePending(emptyList()))
        val rows = placeEtaTurnPlan(listOf(request.copy(turnPlan = onlyPending)), 0, cleared)
        assertNull(rows.single().turnPlan)
        assertNull(cleared.copy(outcome = EtaRunOutcome.Paused).archiveJson())
    }

    @Test fun shortPreviewKeepsLastDoneCurrentAndNextWithoutSortingTheFullPlan() {
        val longer = live.copy(steps = listOf(read, change.copy(status = EtaPlanStatus.Done), change, verify, verify.copy(text = "Review")))
        assertEquals(longer.steps.subList(1, 4), longer.preview())
    }
}
