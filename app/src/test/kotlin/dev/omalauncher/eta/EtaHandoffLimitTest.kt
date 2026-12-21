package dev.omalauncher.eta

import dev.omalauncher.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaHandoffLimitTest {
    private fun draft(history: List<EtaMessage>, evidence: List<EtaRecoveryStep> = emptyList()) =
        etaCodexLimitDraft(history, evidence, { it.replace("secret", "•••") }) { id ->
            when (id) {
                R.string.eta_chat_plan_done -> "Done"
                R.string.eta_chat_plan_last -> "Started"
                R.string.eta_chat_plan_next -> "Next"
                R.string.eta_chat_tool_done -> "%1\$s succeeded"
                R.string.eta_chat_tool_error -> "%1\$s failed"
                else -> "Section"
            }
        }

    @Test fun onlyInterruptedCodexUsageLimitsOfferQwen() {
        val codex = EtaConsoleAgent.Codex
        val limit = EtaDiagnosticsIssue.fromHttpStatus(429)
        val failed = EtaRunOutcome.Failed
        assertTrue(etaCodexLimitHandoff(codex, null, limit, failed))
        assertTrue(etaCodexLimitHandoff(null, EtaProviderId.CODEX, limit, EtaRunOutcome.Paused))
        assertFalse(etaCodexLimitHandoff(EtaConsoleAgent.Qwen, EtaProviderId.CODEX, limit, failed))
        assertFalse(etaCodexLimitHandoff(null, EtaProviderId.OPENAI, limit, failed))
        assertFalse(etaCodexLimitHandoff(codex, null, limit, EtaRunOutcome.Completed))
        assertFalse(etaCodexLimitHandoff(codex, null, limit, EtaRunOutcome.Stopped))
        assertFalse(etaCodexLimitHandoff(codex, null, EtaDiagnosticsIssue.Network, failed))
        assertFalse(etaCodexLimitHandoff(codex, null, EtaDiagnosticsIssue.ToolLimit, failed))
    }

    @Test fun onlyTheCurrentTaskAndItsLatestPlanAreIncluded() {
        val history = listOf(
            EtaMessage("user", "unrelated request"),
            EtaMessage("assistant", "unrelated old answer"),
            EtaMessage("user", "Create a page", attachmentNames = listOf("photo.jpg")),
            EtaMessage("user", "Keep my first page", liveClarification = true),
            EtaMessage("user", "resume marker", recoveryContinuation = true, turnPlan = EtaTurnPlan(listOf(
                EtaPlanStep("Inspect assets", EtaPlanStatus.Done),
                EtaPlanStep("Write page", EtaPlanStatus.Active),
                EtaPlanStep("Check preview", EtaPlanStatus.Pending),
            ))),
            EtaMessage("assistant", "Found secret", providerMessage = "raw response"),
        )
        val steps = listOf(
            EtaRecoveryStep("ok", "inspect", EtaToolStatus.Done, listOf(EtaRecoveryFile("/root/test.owl", "file hash"))),
            EtaRecoveryStep("error", "update", EtaToolStatus.Failed),
        )
        val text = draft(history, steps)
        listOf("Create a page", "photo.jpg", "Keep my first page", "Done\nInspect assets", "Started\nWrite page",
            "Next\nCheck preview", "Found •••", "inspect succeeded", "/root/test.owl", "update failed")
            .forEach { assertTrue(it, it in text) }
        listOf("unrelated", "resume marker", "raw response", "secret", "file hash").forEach { assertFalse(it, it in text) }
    }

    @Test fun quotaHandoffRemovesInvisibleTagsBeforeRedactingTheRequestAndProgress() {
        val tag = String(Character.toChars(0xE0061))
        val text = draft(listOf(
            EtaMessage("user", "Check sec${tag}ret 👩‍💻"),
            EtaMessage("assistant", "Found secre${tag}t"),
        ))
        assertFalse(tag in text)
        assertTrue("Check ••• 👩‍💻" in text)
        assertTrue("Found •••" in text)
    }

    @Test fun continuationHonorsTheSummaryBoundaryAndNeverCopiesRawToolOutput() {
        val history = listOf(
            EtaMessage("user", "old task"),
            EtaMessage(ETA_CONTEXT_BRIEF_ROLE, "saved context"),
            EtaMessage("user", "Add widget"),
            EtaMessage("assistant", "File written"),
            EtaMessage("activity", "", journal = listOf(EtaToolCard("write", EtaToolStatus.Done, "private output"))),
            EtaMessage("user", "продолжай"),
        )
        val text = draft(history)
        listOf("saved context", "Add widget", "File written", "write succeeded", "продолжай")
            .forEach { assertTrue(it, it in text) }
        assertFalse("old task" in text)
        assertFalse("private output" in text)
        assertEquals("", draft(history.take(2)))
    }

    @Test fun longDraftKeepsTheFinalConstraintAndDoesNotSplitEmoji() {
        val request = "Start " + "🌿".repeat(1980) + " keep existing pages"
        val text = draft(listOf(EtaMessage("user", request), EtaMessage("assistant", "🌿".repeat(700))))
        assertTrue(etaContextBriefValid(text))
        assertTrue("Start " in text)
        assertTrue("keep existing pages" in text)
    }

    @Test fun qwenStartsWithAnUnsentDraftAndNoCodexPermissionsOrSession() {
        val image = EtaAttachment.Image("photo.jpg", byteArrayOf(1))
        val text = draft(listOf(EtaMessage("user", "Create a page")))
        val seed = EtaHandoffChoice(console = EtaConsoleAgent.Qwen).seed("/root/project", text, listOf(image))
        assertEquals("/root/project", seed.workspace)
        assertEquals(EtaLocalChat(agent = EtaConsoleAgent.Qwen), seed.localChat)
        assertEquals(EtaDraft(text, listOf(image)), seed.initialDraft)
        assertNull(seed.initialDraft?.queued)
        assertFalse(seed.restoreLegacyDraft)
    }
}
