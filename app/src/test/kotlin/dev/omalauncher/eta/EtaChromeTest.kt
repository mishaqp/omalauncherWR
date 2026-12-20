package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaChromeTest {
    @Test fun displayNamesKeepUnknownModelIdentifiersAndSeparateAccountsIntact() {
        assertEquals("GPT-6.3 Astra", etaHeaderModelName("gpt-6.3-astra"))
        assertEquals("GPT-4o Mini", etaHeaderModelName("gpt-4o-mini"))
        assertEquals("GPT-5.3 Codex", etaHeaderModelName("gpt-5.3-codex"))
        assertEquals("GPT-5", etaHeaderModelName("gpt-5"))
        for (raw in listOf("gpt-6.3-preview-2027", "myhost/gpt-6.3-astra", "qwen4-max",
            "OpenAI 2 · gpt-6.3-astra", "gpt-5-specialist", "gpt-5.3-A", ""))
            assertEquals(raw, etaHeaderModelName(raw))
    }

    @Test fun headerKeepsModelSpaceAndUsesExistingMenuOnNarrowScreens() {
        assertFalse(etaHeaderShowsNewChat(240f, 1f))
        assertTrue(etaHeaderShowsNewChat(320f, 1f))
        assertFalse(etaHeaderShowsNewChat(290f, 1.8f))
        assertTrue(etaHeaderShowsNewChat(370f, 1.4f))
    }

    @Test fun theAccessLabelHasPriorityOverTheDecorativeMark() {
        assertEquals(EtaAccessChip.Full, etaAccessChip(192f, 1f))
        assertEquals(EtaAccessChip.Label, etaAccessChip(141f, 1f))
        assertEquals(EtaAccessChip.Label, etaAccessChip(176f, 1.5f))
        assertEquals(EtaAccessChip.Icon, etaAccessChip(88f, 1f))
        assertEquals(EtaAccessChip.Icon, etaAccessChip(20f, 1.6f))
    }

    @Test fun composerAndPanelNeverShowThePreviousRequestAsActive() {
        val plan = EtaTurnPlan(listOf(EtaPlanStep("Compile", EtaPlanStatus.Active)))
        val request = EtaMessage("user", "Run tests", turnPlan = plan)
        val clarification = EtaMessage("user", "Verbose output", liveClarification = true)
        val history = listOf(request, EtaMessage("assistant", "Testing"), clarification)
        assertSame(plan, etaProgressPlan(history))
        assertNull(etaProgressPlan(history + EtaMessage("user", "New request")))
        assertNull(etaProgressPlan(listOf(request.copy(turnPlan = plan.copy(outcome = EtaRunOutcome.Completed)))))
        assertNull(etaProgressPlan(emptyList()))
    }

    @Test fun controlsNeverReserveTheEntireComposerRow() {
        for (font in listOf(1f, 1.3f, 2f)) for (width in 60..500) {
            val max = etaAccessWidth(width.toFloat(), font)
            assertTrue(max in 48f..maxOf(48f, width - 48f))
            if (width > 250) assertNotEquals(EtaAccessChip.Icon, etaAccessChip(width.toFloat(), font))
        }
    }
}
