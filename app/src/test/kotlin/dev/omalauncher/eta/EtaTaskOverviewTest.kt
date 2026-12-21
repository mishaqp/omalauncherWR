package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaTaskOverviewTest {
    @Test fun changingModelsKeepsTheOriginalTeamLeaderInTheTaskOverview() {
        val first = EtaConfig("same-account", "first")
        val second = first.copy(model = "second")
        val team = EtaTeamProgress(emptyList(), leaderLabel = etaTaskAgentLabel(first, null, null))
        assertEquals("OpenRouter · first", etaTaskAgentLabel(second, null, null, team))
        assertEquals("OpenRouter · second", etaTaskAgentLabel(second, null, null))

        val cli = EtaConsoleAgent.Codex
        val consoleTeam = EtaTeamProgress(emptyList(), leaderLabel = etaTaskAgentLabel(first, cli, "original"))
        assertEquals("Codex · original", etaTaskAgentLabel(first, cli, "new", consoleTeam))
        assertEquals("Codex", etaTaskAgentLabel(first, cli, null))
    }

    @Test fun anUnreportedRunIsDifferentFromAReportedZero() {
        assertFalse(etaTaskUsage(null).available)
        val run = EtaRunTelemetry(began = 1)
        assertFalse(etaTaskUsage(run, EtaCodexContext()).available)
        assertNull(etaTaskUsage(run.copy(reportedTokens = 55)).total)
        val zero = etaTaskUsage(run.copy(usageReports = 1))
        assertTrue(zero.available)
        assertEquals(0L, zero.total)
        assertNull(zero.counts)
    }

    @Test fun contextOccupancyUsesOnlyTheContextReport() {
        val run = EtaRunTelemetry(began = 1, reportedTokens = 450_000, usageReports = 3)
        assertNull(etaTaskUsage(run).percent)
        val context = EtaCodexContext().observe(85)
        assertEquals(85, etaTaskUsage(null, context).percent)
        assertEquals(0, etaTaskUsage(null, context.observe(0)).percent)
        assertEquals(100, etaTaskUsage(null, context.observe(100)).percent)
        assertNull(etaTaskUsage(run, context.observe(null)).percent)
        assertNull(etaTaskUsage(run, context.observe(-1)).percent)
        assertNull(etaTaskUsage(run, context.observe(101)).percent)
    }

    @Test fun latestInputRemainsSeparateFromCumulativeAndCachedTokens() {
        val counts = EtaTokenBreakdown(700, 300, 225)
        val run = EtaRunTelemetry(began = 1, reportedTokens = 1000, usageReports = 2,
            breakdown = counts, breakdownReports = 2, lastInputTokens = 410)
        val report = etaTaskUsage(run)
        assertEquals(410L, report.lastInput)
        assertEquals(1000L, report.total)
        assertEquals(2, report.reports)
        assertEquals(counts, report.counts)
        assertNull(report.percent)
        val partial = etaTaskUsage(run.copy(usageReports = 3))
        assertNull(partial.counts)
        assertEquals(410L, partial.lastInput)
        assertEquals(1000L, partial.total)
    }

    @Test fun invalidBreakdownsNeverInflateTheReportedTotal() {
        val run = EtaRunTelemetry(began = 1, reportedTokens = 100, usageReports = 1,
            breakdown = EtaTokenBreakdown(65, 35, 75), breakdownReports = 1, lastInputTokens = -1)
        val report = etaTaskUsage(run)
        assertEquals(EtaTokenBreakdown(65, 35, null), report.counts)
        assertNull(report.lastInput)
        assertNull(etaTaskUsage(run.copy(reportedTokens = 99)).counts)
        assertNull(etaTaskUsage(run.copy(breakdown = EtaTokenBreakdown(Long.MAX_VALUE, 1, null))).counts)
        assertFalse(etaTaskUsage(run.copy(reportedTokens = -1)).available)
    }

    @Test fun liveTeamReportsAreAddedOnceAndNeverChangeTheLeaderContext() {
        val progress = EtaTeamProgress(listOf(
            EtaTeamMemberProgress(EtaTeamRole.Planning, "planner", state = EtaTeamState.Done,
                usage = EtaWorkshopUsage(1, 1, 40, EtaTokenBreakdown(32, 8, 3))),
            EtaTeamMemberProgress(EtaTeamRole.Testing, "tester", state = EtaTeamState.Running),
        ))
        val run = EtaRunTelemetry(began = 1, reportedTokens = 55, usageReports = 1,
            breakdown = EtaTokenBreakdown(40, 15, 5), breakdownReports = 1, lastInputTokens = 40)
        val live = etaTaskUsage(run, team = progress)
        assertEquals(95L, live.total)
        assertEquals(2, live.reports)
        assertEquals(40L, live.lastInput)
        assertEquals(EtaTokenBreakdown(72, 23, 8), live.counts)
        assertNull(live.percent)
        val finished = run.including(progress).copy(ended = 100)
        assertEquals(live, etaTaskUsage(finished, team = progress))
    }

    @Test fun planEditsAndClarificationsNeverReplaceTheSelectedTask() {
        val first = EtaMessage("user", "First", artifactTurnId = "one")
        val next = EtaMessage("user", "Next", artifactTurnId = "two",
            turnPlan = EtaTurnPlan(listOf(EtaPlanStep("Verify", EtaPlanStatus.Active))))
        val history = listOf(first, next, next.copy(text = "Edit", planRevision = true),
            next.copy(text = "Clarification", liveClarification = true), next.copy(role = "assistant", text = "Reply"))
        assertSame(first, etaTaskRequest(history, "one"))
        assertSame(next, etaTaskRequest(history, "two"))
        assertSame(next, etaTaskRequest(history, null))
        assertNull(etaTaskRequest(history, "wrong"))
    }
}
