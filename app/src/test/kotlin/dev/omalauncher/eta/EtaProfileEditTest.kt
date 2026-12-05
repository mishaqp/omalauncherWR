package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EtaProfileEditTest {
    private val codex = EtaProviderId.CODEX
    private val old = EtaCodexSession("account", "subject", "access", "refresh", 1)
    private val empty = EtaProfiles(null, emptyList())

    @Test
    fun blankKeyUsesTheCurrentStoredKeyAndCannotReviveADisconnectedProvider() {
        val provider = EtaProviderId.DEEPSEEK
        val current = EtaConfig("new-key-value-1234", "current", provider)
        val stored = EtaProfiles(current.profileKey, listOf(current))

        assertNull(empty.withConfiguredModel(provider, "model", "", null))
        assertEquals(current.apiKey, stored.withConfiguredModel(provider, "model", "", null)?.active?.apiKey)
        assertEquals("typed-key-value-1234", empty.withConfiguredModel(provider, "model", "typed-key-value-1234", null)?.active?.apiKey)
    }

    @Test
    fun codexModelEditUsesRefreshedSessionAndRejectsRemovalOrAccountChanges() {
        fun stored(session: EtaCodexSession): EtaProfiles {
            val current = EtaConfig("", "current", codex, session)
            return EtaProfiles(current.profileKey, listOf(current))
        }
        val fresh = old.copy(accessToken = "new-access", refreshToken = "new-refresh")
        assertEquals(fresh, stored(fresh).withConfiguredModel(codex, "model", "", old)?.active?.codex)
        assertNull(empty.withConfiguredModel(codex, "model", "", old))
        assertNull(stored(fresh.copy(accountId = "other")).withConfiguredModel(codex, "model", "", old))
        assertNull(stored(fresh.copy(subject = "other")).withConfiguredModel(codex, "model", "", old))
    }

    @Test
    fun codexSummaryCapabilityIsNotInheritedByAnUnknownModel() {
        val current = EtaConfig("", "known", codex, old, codexSummaries = true)
        val stored = EtaProfiles(current.profileKey, listOf(current))
        assertEquals(true, stored.withConfiguredModel(codex, "known", "", old)?.active?.codexSummaries)
        assertEquals(false, stored.withConfiguredModel(codex, "unknown", "", old)?.active?.codexSummaries)
    }

    @Test
    fun catalogRefreshUsesTheSavedCodexProfileAndOnlyRetainsSupportedEffort() {
        val high = EtaReasoningEffort.HIGH
        val low = EtaReasoningEffort.LOW
        val current = EtaConfig("", "known", codex, old,
            codexReasoning = EtaReasoningOptions("known", listOf(low, high)), reasoningEffort = high)
        val other = EtaConfig("api-key-value-1234", "deepseek", EtaProviderId.DEEPSEEK)
        val stored = EtaProfiles(current.profileKey, listOf(current, other))
        val offers = listOf(EtaCodexModel("known", "Friendly", true, EtaReasoningOptions("known", listOf(low))))
        val refreshed = stored.withCodexCatalog(old, offers, preferCodex = false)
        assertEquals("Friendly", refreshed.active?.modelLabel)
        assertEquals(listOf(low), refreshed.active?.availableReasoning)
        assertNull(refreshed.active?.effectiveReasoning)
        assertEquals(other, refreshed.profiles.last())
        val noCapability = refreshed.withConfiguredModel(codex, "unknown", "", old)?.active
        assertEquals(emptyList<EtaReasoningEffort>(), noCapability?.availableReasoning)
        assertNull(noCapability?.effectiveReasoning)
    }
}
