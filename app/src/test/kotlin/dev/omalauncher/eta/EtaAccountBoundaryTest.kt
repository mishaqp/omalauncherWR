package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaAccountBoundaryTest {
    private val session = EtaCodexSession("account-a", "subject-a", "token-a", "refresh-a", 1)
    private val first = EtaConfig("", "same", EtaProviderId.CODEX, session)
    private val initial = EtaProfiles(first.profileKey, listOf(first))
    private val others = listOf(session.copy(accountId = "account-b"), session.copy(subject = "subject-b"))

    @Test fun changingEitherCodexIdentityFieldCannotRebindAConversationOnTheSameModel() {
        for (next in others) {
            val changed = initial.withCodexCatalog(next, listOf(EtaCodexModel("same", "Same", false)), true)
            val reopened = EtaProfilesCodec.decode(EtaProfilesCodec.encode(changed))
            assertEquals(next, reopened.active?.codex)
            assertNotEquals(first.profileKey, reopened.selected)
            assertNull(reopened.forConversation(first.profileKey))
        }
    }

    @Test fun legacySelectionKeepsTheModelButDoesNotClaimUnownedConversations() {
        val old = """{"selected":"CODEX:same","items":[{"provider":"CODEX","key":"","model":"same",
            "codex":{"account":"account-a","subject":"subject-a","access":"token-a","refresh":"refresh-a","expires":1}}]}"""
        val reopened = EtaProfilesCodec.decode(old)
        assertEquals(first, reopened.active)
        assertNull(reopened.forConversation("CODEX:same"))
        assertFalse(EtaMessage("tool", "private", providerOrigin = first.provider).matchesProvider(first.provider, first.profileKey))
    }

    @Test fun refreshedTokensPreserveTheConversationWithoutEmbeddingCredentials() {
        val fresh = session.copy(accessToken = "rotated", refreshToken = "rotated-refresh", expiresAt = 100)
        val changed = initial.withCodexCatalog(fresh, emptyList(), false)
        val key = first.profileKey
        assertEquals(fresh, changed.forConversation(key)?.codex)
        assertTrue(etaProfileKeyValid(key))
        assertTrue(etaConsoleOptionIdValid(key))
        for (secret in listOf(session.accountId, session.subject, session.refreshToken, session.accessToken)) {
            assertFalse(key.contains(secret))
        }
    }

    @Test fun processRestartPreservesToolOwnershipAndDoesNotExposePrivateTextToAnotherAccount() {
        val id = "11111111-2222-4333-8444-555555555555"
        val files = mutableMapOf<String, String>()
        fun archive() = EtaConversationArchive("history.bin", { key, _ -> files[key] },
            { key, value -> files[key] = value }, { files.remove(it) })
        fun entry(role: String, text: String, body: String? = null) =
            EtaMessage(role, text, body, first.provider, providerProfileKey = first.profileKey)
        val records = listOf(
            entry("user", "private question"),
            entry("assistant", "private reply", """{"role":"assistant","content":"private reply","tool_calls":[
                {"id":"private-id","function":{"name":"inspect_home","arguments":"{}"}}]}"""),
            entry("tool", "private tool", """{"role":"tool","tool_call_id":"private-id"}"""),
        )
        archive().save(id, null, records, profileKey = first.profileKey, inFlight = true)
        val restored = archive().history(id)
        assertEquals(first.profileKey, restored.profileKey)
        assertEquals(records, restored.messages)
        assertEquals(3, AgentConversationCodec.restore(restored.messages, first.provider, first.profileKey).size)
        for (other in others) {
            val target = first.copy(codex = other)
            assertTrue(AgentConversationCodec.restore(restored.messages, target.provider, target.profileKey).isEmpty())
        }
    }
}
