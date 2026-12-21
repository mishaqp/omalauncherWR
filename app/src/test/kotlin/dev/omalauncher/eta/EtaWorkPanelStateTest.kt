package dev.omalauncher.eta

import dev.omalauncher.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EtaWorkPanelStateTest {
    private val codex = EtaConsoleAgent.Codex
    private val qwen = EtaConsoleAgent.Qwen
    private val profile = EtaConfig("key", "api-model")

    @Test fun handoffKeepsTheFirstOfferedAgentEvenWhenArchStopsAndProfilesChange() {
        val profiles = listOf(profile)
        assertNull(etaHandoffSelection(null, emptyList(), emptyList()))
        val original = etaHandoffSelection(null, listOf(qwen), profiles)
        assertEquals(qwen.bin, original)
        val offline = etaHandoffSelection(original, emptyList(), profiles)
        assertEquals(qwen.bin, offline)
        assertNull(etaHandoffTarget(offline, emptyList(), profiles))
        assertEquals(EtaHandoffChoice(console = qwen), etaHandoffTarget(offline, listOf(codex, qwen), profiles))
        val firstApi = etaHandoffSelection(null, emptyList(), profiles)
        assertEquals(profile.conversationKey, firstApi)
        assertEquals(firstApi, etaHandoffSelection(firstApi, listOf(codex), emptyList()))
    }

    @Test fun anExplicitHandoffTargetSurvivesReorderingAndNeverFallsBackToAnotherAgent() {
        val consoles = listOf(codex, qwen)
        val profiles = listOf(profile)
        assertEquals(EtaHandoffChoice(console = codex), etaHandoffTarget(null, consoles, profiles))
        assertEquals(EtaHandoffChoice(console = qwen), etaHandoffTarget(qwen.bin, consoles, profiles))
        assertEquals(EtaHandoffChoice(profileKey = profile.conversationKey), etaHandoffTarget(profile.conversationKey, consoles, profiles))
        assertNull(etaHandoffTarget(qwen.bin, listOf(codex), profiles))
        assertNull(etaHandoffTarget(profile.conversationKey, consoles, emptyList()))
    }

    @Test fun aHandoffCannotFollowReplacementApiCredentialsOnTheSameModel() {
        val selected = etaHandoffSelection(null, emptyList(), listOf(profile))
        assertNull(etaHandoffTarget(selected, emptyList(), listOf(profile.copy(apiKey = "another-key"))))
    }

    @Test fun recoveryRequiresArchForConsoleChatsAndAProfileForApiChats() {
        for (console in listOf(codex, qwen)) {
            assertEquals(R.string.eta_console_linux_stopped, etaRecoveryBlock(console, true, false, emptyList()))
            assertNull(etaRecoveryBlock(console, true, true, emptyList()))
        }
        assertEquals(R.string.eta_chat_profile_missing, etaRecoveryBlock(null, false, true, emptyList()))
        assertNull(etaRecoveryBlock(null, true, false, emptyList()))
    }

    @Test fun anUnreadableJournalBlocksLocalRecoveryUntilASuccessfulRecheck() {
        assertEquals(R.string.eta_recovery_read_failed, etaRecoveryBlock(codex, true, true, checks = null))
        assertNull(etaRecoveryBlock(codex, true, true, checks = emptyList()))
        assertNull(etaRecoveryBlock(null, true, false, checks = null))
    }

    @Test fun consoleRecoveryWaitsForPermissionReviewAndRejectsReadOnlySessions() {
        val pending = EtaAccessSelection(EtaAccessGrant(EtaAccessMode.Arch))
        assertEquals(R.string.eta_access_review, etaRecoveryBlock(codex, true, true, emptyList(), access = pending))
        assertEquals(R.string.eta_access_blocked, etaRecoveryBlock(qwen, true, true, emptyList(), mode = EtaAccessMode.ReadOnly))
        assertNull(etaRecoveryBlock(codex, true, true, emptyList(), access = pending.finish(null), mode = EtaAccessMode.Arch))
        assertNull(etaRecoveryBlock(null, true, false, emptyList(), access = pending, mode = EtaAccessMode.ReadOnly))
    }

    @Test fun manualRecoveryBlocksUnresolvedLocalActionsButAllowsApiAndReadOnlySteps() {
        val search = EtaRecoveryCheck(EtaRecoveryStep("req:1", "webSearch", EtaToolStatus.Running), emptyList())
        val command = EtaRecoveryCheck(EtaRecoveryStep("req:2", "commandExecution", EtaToolStatus.Stopped), emptyList())
        val checks = listOf(search, command)
        assertEquals(R.string.eta_recovery_uncertain, etaRecoveryBlock(qwen, true, true, checks))
        assertNull(etaRecoveryBlock(null, true, false, checks))
        assertNull(etaRecoveryBlock(qwen, true, true, listOf(search)))
        val unresolved = search.copy(step = search.step.copy(unresolvedEarlier = true))
        assertEquals(R.string.eta_recovery_uncertain, etaRecoveryBlock(codex, true, true, listOf(unresolved)))
    }

    @Test fun anUnfinishedLegacyStepStillBlocksLocalRecoveryWhenItsLabelCannotBeShown() {
        val last = EtaSavedStep("legacy command", completed = false)
        assertEquals(R.string.eta_recovery_uncertain, etaRecoveryBlock(codex, true, true, emptyList(), last))
        assertNull(etaRecoveryBlock(codex, true, true, emptyList(), last.copy(completed = true)))
    }
}
