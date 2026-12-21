package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaTaskSwitchTest {
    private val first = EtaTaskRecord("same-id", "clock.owl", "owner", "turn-1", 10)
    private val entry = EtaLaunchContext(EtaEntryOrigin.WidgetMenu, "clock.owl", "main", 3)

    @Test fun onlyTheOriginalRunningTurnAndScopeAcceptASwitchOrStop() {
        assertTrue(first.matchesActive(first, first.sessionId, entry, running = true))
        assertFalse(first.matchesActive(first.copy(turn = "follow-up"), first.sessionId, entry, running = true))
        assertFalse(first.matchesActive(null, first.sessionId, entry, running = true))
        assertFalse(first.matchesActive(first, first.sessionId, entry, running = false))
        assertFalse(first.matchesActive(first, "different", entry, running = true))
        assertFalse(first.matchesActive(first, first.sessionId, entry.copy(target = "other.owl"), running = true))
        assertFalse(first.matchesActive(first, first.sessionId, EtaLaunchContext.Settings, running = true))
        val finished = first.copy(outcome = EtaRunOutcome.Completed)
        assertFalse(finished.matchesActive(finished, first.sessionId, entry, running = true))
    }

    @Test fun aPreviewRequiresTheRecordedOwnerAtBothEndsAndTheSameWidgetScope() {
        assertTrue(first.canPreview("owner", "clock.owl", "owner"))
        assertFalse(first.canPreview("owner", "clock.owl", "other"))
        assertFalse(first.canPreview("other", "clock.owl", "owner"))
        assertFalse(first.canPreview("owner", null, "owner"))
        assertFalse(first.canPreview(null, "clock.owl", "owner"))
        assertFalse(first.canPreview("owner", "clock.owl", null))
        assertTrue(first.copy(target = null).canPreview("owner", null, "owner"))
    }

    @Test fun theSwitcherUsesTheRecordedTurnAndNeverFallsBackToAnotherPromptOrDraft() {
        val prompt = EtaMessage("user", "First", artifactTurnId = first.turn)
        val rows = listOf(prompt, prompt.copy(text = "Next", artifactTurnId = "turn-2"),
            prompt.copy(text = "A live clarification", liveClarification = true))
        assertEquals("First", first.switchPreview(rows, emptyList()))
        assertNull(first.copy(turn = "expired").switchPreview(rows, emptyList()))
        val account = EtaConfig("new-key", "model")
        assertEquals("[redacted]", first.switchPreview(listOf(prompt.copy(text = "new-key")), listOf(account)))
    }

    @Test fun oneTaskOpensDirectlyAndMoreThanOneOffersAChoice() {
        assertFalse(etaOffersTaskSwitch(0))
        assertFalse(etaOffersTaskSwitch(1))
        assertTrue(etaOffersTaskSwitch(2))
        assertTrue(etaOffersTaskSwitch(11))
    }
}
