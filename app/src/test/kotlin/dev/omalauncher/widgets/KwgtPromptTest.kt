package dev.omalauncher.widgets

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KwgtPromptTest {
    private val session = KwgtWidgets.Session("test-draft", -1, 5, 6, face = "studio.owl")

    @Test fun creationUsesTheCapabilityGuideAndChecksBothPlacementModes() {
        val prompt = newKwgtCommand("qwen", session)
        assertTrue(prompt.contains("omalauncher kwgt capabilities"))
        assertTrue(prompt.contains("Compose by intent"))
        assertTrue(prompt.contains("kwgt check-free and apply-free"))
        assertTrue(prompt.indexOf("omalauncher kwgt check test-draft") in
            0 until prompt.indexOf("omalauncher kwgt apply test-draft"))
        assertTrue(prompt.contains("kwgt inspect"))
        assertTrue(prompt.contains("kwgt capture"))
        assertTrue(prompt.contains("image-capable tool"))
    }

    @Test fun editChecksTheSameDraftWithoutReplacingItsInteractionsOrFrame() {
        val prompt = editKwgtCommand("codex", session.copy(seedPath = "/root/.config/omalauncher/kwgt/seed"))
        assertTrue(prompt.contains("Compose by intent"))
        assertTrue(prompt.contains("touch actions and Flows"))
        assertTrue(prompt.indexOf("omalauncher kwgt check test-draft") in
            0 until prompt.indexOf("omalauncher kwgt apply test-draft"))
        assertTrue(prompt.contains("without dimensions"))
        assertFalse(prompt.contains("kwgt apply-free"))
        assertTrue(prompt.contains("thumbnail and live actions separately"))
        assertTrue(prompt.contains("kwgt capture <id> --series"))
    }
}
