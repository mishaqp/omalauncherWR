package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaProfileEditTest {
    private val codex = EtaProviderId.CODEX
    private val old = EtaCodexSession("account", "subject", "access", "refresh", 1)
    private val empty = EtaProfiles(null, emptyList())
    private val custom = EtaProviderId.CUSTOM
    private val firstUrl = "https://models.example.com/team-a/v1"
    private val firstKey = "first-private-token"

    @Test
    fun customModelsAndCredentialsBelongToAnExactServerAndPath() {
        val first = empty.withConfiguredModel(custom, "same", firstKey, null, "$firstUrl/")!!
        val original = first.active!!
        assertEquals(firstUrl, original.baseUrl)
        val secondUrl = "https://models.example.com/team-b/v1"
        val second = first.withConfiguredModel(custom, "same", "", null, secondUrl)!!
        val third = second.withConfiguredModel(custom, "same", "other-secret-key", null, "https://other.example.com/team-a/v1")!!
        assertEquals("", second.active!!.apiKey)
        assertEquals(3, third.profiles.map { it.profileKey }.distinct().size)
        assertEquals(3, third.profiles.map { it.modelLabel }.distinct().size)
        val extra = third.withConfiguredModel(custom, "another", "", null, firstUrl)!!
        assertEquals(firstKey, extra.active!!.apiKey)
        val rotated = extra.withConfiguredModel(custom, "same", "updated-key", null, firstUrl)!!
        assertEquals(original.profileKey, rotated.selected)
        assertEquals(4, rotated.profiles.size)
        assertEquals(listOf("updated-key", "updated-key"), rotated.profiles.filter { it.baseUrl == firstUrl }.map { it.apiKey })
        assertEquals(second.active, rotated.forConversation(second.selected))
        assertEquals(third.active, rotated.forConversation(third.selected))
        assertEquals(rotated, EtaProfilesCodec.decode(EtaProfilesCodec.encode(rotated)))
    }

    @Test
    fun customIdentityFitsTheArchiveAndWorkshopWithoutIncludingPrivatePaths() {
        val model = "q".repeat(ETA_MODEL_ID_LIMIT)
        val config = empty.withConfiguredModel(custom, model, firstKey, null, firstUrl)!!.active!!
        assertEquals(model, config.model)
        assertTrue(config.modelLabel.contains("models.example.com"))
        assertTrue(etaProfileKeyValid(config.profileKey))
        assertTrue(etaConsoleOptionIdValid(config.profileKey))
        assertTrue(config.modelLabel.length <= 256)
        for (text in listOf(config.profileKey, config.modelLabel, config.toString())) {
            assertFalse(text.contains("team-a"))
            assertFalse(text.contains(firstKey))
        }
        assertFalse(config.profileKey.contains("models.example.com"))
        assertNotEquals(config.profileKey, config.copy(model = "other").profileKey)
    }

    @Test
    fun customProfilesRejectMissingAddressesAndCredentialsInMetadata() {
        assertNull(empty.withConfiguredModel(custom, "model", firstKey, null))
        assertNull(empty.withConfiguredModel(custom, "model", firstKey, null, "bad/path"))
        assertNull(empty.withConfiguredModel(custom, firstKey, firstKey, null, firstUrl))
        assertNull(empty.withConfiguredModel(custom, "model", firstKey, null, "$firstUrl/$firstKey"))
        assertNull(empty.withConfiguredModel(custom, "model", "key\nvalue", null, firstUrl))
        val stored = empty.withConfiguredModel(custom, "model", firstKey, null, firstUrl)!!
        assertNull(stored.withConfiguredModel(custom, "second", "", null, "$firstUrl/$firstKey"))
    }

    @Test
    fun olderProfilesKeepTheirIdsAndBrokenCustomProfilesCannotFallBackToABuiltInServer() {
        val data = """{"selected":"OPENAI:chat","items":[
            {"provider":"OPENAI","key":"builtin-key-123","model":"chat"},
            {"provider":"CUSTOM","key":"private-key","model":"chat"},
            {"provider":"CUSTOM","key":"private-key","model":"chat","base_url":"bad/path"}
        ]}"""
        val original = EtaProfilesCodec.decode(data)
        assertEquals("OPENAI:chat", original.active!!.profileKey)
        assertEquals(1, original.profiles.size)
        val customAdded = original.withConfiguredModel(custom, "chat", "", null, firstUrl)!!
        assertEquals("", customAdded.active!!.apiKey)
        assertEquals(original.active, customAdded.forConversation("OPENAI:chat"))
        assertEquals(customAdded, EtaProfilesCodec.decode(EtaProfilesCodec.encode(customAdded)))
    }

    @Test
    fun profileWritesLeaveRoomForTheIvAndTagWithinTheReadLimit() {
        fun profiles(token: String, suffix: String = ""): EtaProfiles {
            val session = old.copy(refreshToken = token)
            return EtaProfiles(null, List(16) {
                EtaConfig("", "模型-$it" + if (it == 0) suffix else "", codex, session)
            })
        }
        val maxBytes = 1_048_576 - 12 - 16
        val remaining = maxBytes - EtaProfilesCodec.encode(profiles("x")).encodeToByteArray().size
        val token = "x".repeat(1 + remaining / 16)
        val suffix = "a".repeat(remaining % 16)
        val fits = profiles(token, suffix)
        val encoded = EtaProfilesCodec.encode(fits)
        assertEquals(maxBytes, encoded.encodeToByteArray().size)
        assertEquals(fits, EtaProfilesCodec.decode(encoded))
        assertThrows(IllegalArgumentException::class.java) { EtaProfilesCodec.encode(profiles(token, suffix + "a")) }
    }

    @Test
    fun modelsSharingCredentialsOnlyScanTheReplyOnceAndKeepDistinctTokensProtected() {
        val common = List(12) { EtaConfig("", "model-$it", codex, old) }
        val rotated = common.first().copy(codex = old.copy(refreshToken = "rotated"))
        val other = common.first().copy(codex = old.copy(accessToken = "other"))
        val api = EtaConfig("api-key-value", "first")
        val all = common + listOf(rotated, other, api, api.copy(model = "second"))
        val stored = EtaProfiles(null, all)
        assertEquals(16, stored.profiles.size)
        assertEquals(listOf(common.first(), rotated, other, api), stored.distinctCredentials)
        val sample = "ess refresh rotated other api-key-value"
        val output = stored.distinctCredentials.fold(sample) { text, profile -> profile.redact(text, "acc") }
        assertEquals(List(5) { "[redacted]" }.joinToString(" "), output)
    }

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
