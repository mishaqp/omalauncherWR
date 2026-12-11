package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaHostContractsTest {
    @Test fun aCredentialSpanningAClarificationCannotBeReconstructedFromTheNextBubble() {
        val config = EtaConfig("alphaOMEGA", "test")
        assertEquals("[redacted] / [redacted]", config.redact("OMEGA / alphaOMEGA", "Token alpha"))
        assertEquals("a different reply", config.redact("a different reply", "Token alpha"))
        assertEquals("", config.redact("", "Token alpha"))
    }
    @Test
    fun codexChatGptIsNotAnApiKeyProviderAndDeepSeekIsDirect() {
        assertEquals("https://api.deepseek.com/chat/completions", EtaProviderId.DEEPSEEK.completionsUrl)
        assertEquals(null, EtaProviderId.CODEX.completionsUrl)
    }

    @Test
    fun legacyProfileRetainsProviderAndSelectionStaysSeparateFromSecret() {
        assertEquals(EtaProviderId.OPENROUTER, EtaConfig("legacy-api-key", "vendor/model").provider)
        val context = EtaLaunchContext(EtaEntryOrigin.Widget, "kwgt:151", "primary", 2)
        val result = context.snapshot("primary", 5, "ash", true)
        assertEquals("widget", result.getString("origin"))
        assertEquals("kwgt:151", result.getString("target"))
        assertEquals(2, result.getInt("entryPage"))
        assertEquals(5, result.getInt("livePage"))
        val face = context.copy(target = "face.owl", page = -2).snapshot("primary", 5, null, false)
        assertEquals(-2, face.getInt("entryPage"))
    }

    @Test
    fun codexAccountCannotLeakTokensAndBlankKeyDoesNotBlockPrompts() {
        val config = EtaConfig("", "gpt-5.3-codex", EtaProviderId.CODEX,
            EtaCodexSession("account-1", "user-2", "access-token", "refresh-token", 1))
        assertFalse(config.hasSecretIn("Move the selected widget"))
        assertTrue(config.hasSecretIn("token access-token"))
        assertEquals("found [redacted] / [redacted]", config.redact("found access-token / refresh-token"))
        assertFalse(config.toString().contains("refresh-token"))
        assertFalse(config.codex.toString().contains("refresh-token"))
    }

    @Test
    fun historyTruncationDoesNotSplitEmojiAtTitleOrPreviewBoundary() {
        for (limit in listOf(100, 140)) {
            val before = "a".repeat(limit - 1)
            assertEquals(before, (before + "🙂rest").etaTextPrefix(limit))
            assertEquals(before + "🙂", (before + "🙂rest").etaTextPrefix(limit + 1))
        }
    }
}
