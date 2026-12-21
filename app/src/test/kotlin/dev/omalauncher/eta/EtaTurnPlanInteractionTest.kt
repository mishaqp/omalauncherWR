package dev.omalauncher.eta

import dev.omalauncher.R
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaTurnPlanInteractionTest {
    private val first = EtaPlanStep("Inspect", EtaPlanStatus.Done)
    private val active = EtaPlanStep("Change", EtaPlanStatus.Active)
    private val later = EtaPlanStep("Verify", EtaPlanStatus.Pending)
    private val live = EtaTurnPlan(listOf(first, active, later))

    @Test fun archivedOutcomeNeverCompletesRemainingStepsOrClaimsTheyAreStillActive() {
        assertEquals(1, live.completedCount)
        assertEquals(1, live.currentIndex)
        assertEquals(R.string.eta_chat_plan_now, live.stepLabel(active.status))
        for (outcome in EtaRunOutcome.entries) {
            val archived = checkNotNull(decodeEtaTurnPlan(live.copy(outcome = outcome).archiveJson()))
            assertEquals(1, archived.completedCount)
            assertNull(archived.currentIndex)
            assertEquals(R.string.eta_chat_plan_last, archived.stepLabel(active.status))
            assertEquals(R.string.eta_plan_pending, archived.stepLabel(later.status))
            assertEquals(R.string.eta_chat_plan_done, archived.stepLabel(first.status))
        }
    }

    @Test fun navigationFollowsUniqueMovedStepsButCannotCrossThePlanOrShowAnUnrelatedStep() {
        val selected = checkNotNull(live.selection(1))
        val moved = EtaTurnPlan(listOf(later, first, active.copy(status = EtaPlanStatus.Done)))
        assertEquals(2, selected.resolve(moved))
        assertEquals(1, selected.resolve(live))
        assertNull(selected.resolve(EtaTurnPlan(listOf(first, later))))
        assertNull(selected.resolve(EtaTurnPlan(listOf(active, later, active))))
        assertNull(live.selection(-1))
        assertNull(live.selection(3))
        assertNull(EtaTurnPlan(emptyList()).currentIndex)
        assertNull(etaProgressPlan(listOf(EtaMessage("user", "Request", turnPlan = EtaTurnPlan(emptyList())))))
        assertEquals(listOf(first, active, later), live.steps)
    }

    @Test fun compactPositionsReferToTheOriginalStepsEvenWithDuplicateLabels() {
        val plan = EtaTurnPlan(List(35) { first } + listOf(active) + List(4) { later })
        assertEquals(listOf(34, 35, 36), plan.previewIndices())
        assertEquals(35, plan.currentIndex)
        assertEquals(35, plan.completedCount)
        assertEquals(36, plan.selection(36)?.resolve(plan))
        val done = plan.copy(steps = List(40) { first })
        assertEquals(listOf(37, 38, 39), done.previewIndices())
        assertNull(done.currentIndex)
        assertEquals(40, done.completedCount)
    }

    @Test fun aFailedTurnKeepsItsConfirmedOperationsSeparateFromItsOutcome() {
        val completed = List(7) { EtaToolCard("command", EtaToolStatus.Done) }
        val mixed = completed + EtaToolStatus.entries.filterNot { it == EtaToolStatus.Done }.map { EtaToolCard("other", it) }
        assertEquals(7, etaInterruptedActions(EtaRunOutcome.Failed, completed))
        assertEquals(7, etaInterruptedActions(EtaRunOutcome.Failed, mixed))
        assertEquals(7, etaInterruptedActions(EtaRunOutcome.Paused, mixed))
        assertEquals(7, etaInterruptedActions(EtaRunOutcome.Stopped, mixed))
        assertEquals(0, etaInterruptedActions(EtaRunOutcome.Completed, completed))
        assertEquals(0, etaInterruptedActions(null, mixed))
    }

    @Test fun apiAndCliPlansHaveIdenticalReadOnlyNavigation() {
        var reported: EtaTurnPlan? = null
        val control = EtaApiControl(onPlan = { reported = it })
        control.reportPlan(JSONObject("""{"completed":["Inspect"],"in_progress":"Change","pending":["Verify"]}"""))
        val cli = decodeEtaPlanSteps(JSONArray("""[
            {"step":"Inspect","status":"completed"},{"step":"Change","status":"inProgress"},
            {"step":"Verify","status":"pending"}]"""), "step", "inProgress")
        val plan = checkNotNull(reported)
        assertEquals(live, plan)
        assertEquals(live, EtaTurnPlan(checkNotNull(cli)))
        assertEquals(2, plan.selection(2)?.resolve(plan))
        assertNull(control.pending)
        assertEquals(EtaControlPhase.Active, control.phase)
    }
}
