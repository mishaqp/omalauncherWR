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
            assertEquals(R.string.eta_console_linux_stopped, etaRecoveryBlock(console, configured = true, archAvailable = false))
            assertNull(etaRecoveryBlock(console, configured = true, archAvailable = true))
        }
        assertEquals(R.string.eta_chat_profile_missing, etaRecoveryBlock(null, configured = false, archAvailable = true))
        assertNull(etaRecoveryBlock(null, configured = true, archAvailable = false))
    }
}
