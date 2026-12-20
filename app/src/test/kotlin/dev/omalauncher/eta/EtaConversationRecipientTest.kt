package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaConversationRecipientTest {
    private val current = EtaConfig("secret-key-value", "chat", EtaProviderId.OPENAI)
    private val other = current.copy(apiKey = "another-secret")
    private val sibling = current.copy(model = "alternate")
    private val catalog = EtaProfiles(other.profileKey, listOf(other))

    @Test fun anUnboundConsoleDoesNotBorrowAnApiIdentityForItsFirstMessage() {
        for (agent in EtaConsoleAgent.entries) {
            val draft = catalog.boundConversation(null, hasHistory = false, console = agent)
            val queued = catalog.boundConversation(null, hasHistory = true, console = agent)
            assertNull(draft)
            assertEquals(draft, queued)
            assertNull(catalog.boundConversation(current.conversationKey, hasHistory = false, console = agent))
            assertEquals(other, catalog.boundConversation(other.conversationKey, hasHistory = false, console = agent))
            assertEquals(other, catalog.boundConversation(other.conversationKey, hasHistory = true, console = agent))
        }
        assertEquals(other, catalog.boundConversation(null, hasHistory = false))
        assertNull(catalog.boundConversation(null, hasHistory = true))
    }

    @Test fun changingApiCredentialLeavesTheProviderSettingButDoesNotReclaimChatsOrQueues() {
        for (provider in EtaProviderId.entries.filterNot { it == EtaProviderId.CODEX }) {
            val url = "https://example.test/team/v1".takeIf { provider == EtaProviderId.CUSTOM }
            val model = current.copy(provider = provider, baseUrl = url)
            val rotated = model.copy(apiKey = other.apiKey)
            val profiles = EtaProfiles(rotated.profileKey, listOf(rotated))
            val restored = EtaProfilesCodec.decode(EtaProfilesCodec.encode(profiles))
            assertEquals(rotated, restored.active)
            assertNotEquals(model.conversationKey, rotated.conversationKey)
            assertNull(restored.boundConversation(model.conversationKey, true))
            assertNull(restored.boundConversation(model.conversationKey, false))
            assertEquals(rotated, restored.boundConversation(rotated.conversationKey, true))
            assertFalse(rotated.conversationKey.contains(rotated.apiKey))
            assertFalse(rotated.conversationKey.contains("example.test"))
            assertTrue(etaProfileKeyValid(rotated.conversationKey))
        }
    }

    @Test fun unownedLegacyHistoryNeverUsesTheActiveProfileOrAPendingModelOverride() {
        for (binding in listOf(null, "OPENAI:chat", "CODEX:chat", "legacy")) {
            val restored = etaRestoredProfile(binding, other.conversationKey, true)
            assertNull(catalog.boundConversation(restored, true))
        }
        assertEquals(other, catalog.boundConversation(null, false))
        assertEquals(other, catalog.boundConversation(other.conversationKey, true))
    }

    @Test fun restoredModelChoiceMayOnlyOverrideWithinTheSameRecipient() {
        assertEquals(current.conversationKey, etaRestoredProfile(current.conversationKey, other.conversationKey, true))
        assertEquals(sibling.conversationKey, etaRestoredProfile(current.conversationKey, sibling.conversationKey, true))
        assertNull(catalog.boundConversation(etaRestoredProfile(current.conversationKey, other.conversationKey, true), true))
    }

    @Test fun unrelatedAccountCannotReceiveATurnEvenWhenOnlyPlainTextSurvives() {
        val history = listOf(EtaMessage("user", "private question", providerOrigin = current.provider,
            providerProfileKey = current.conversationKey), EtaMessage("assistant", "private answer"))
        assertTrue(history.maySendHistoryTo(sibling.conversationKey))
        assertFalse(history.maySendHistoryTo(other.conversationKey))
        assertEquals(2, AgentConversationCodec.restore(history, sibling.provider, sibling.conversationKey).size)
        assertTrue(AgentConversationCodec.restore(history, other.provider, other.conversationKey).isEmpty())
    }

    @Test fun sameApiKeyAtDifferentHostsGetsDifferentOwners() {
        val hostA = current.copy(provider = EtaProviderId.CUSTOM, baseUrl = "https://example.test/team-a")
        val hostB = hostA.copy(baseUrl = "https://example.test/team-b")
        assertNotEquals(hostA.conversationKey.etaRecipient(), hostB.conversationKey.etaRecipient())
    }
}
