package dev.omalauncher.eta

import dev.omalauncher.linux.PhoneBridge.Answer
import dev.omalauncher.widgets.lang.Json
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class EtaKustomBridgeTest {
    @Test fun discoversCapabilitiesAndRequestsOnlyAnExactPreviewWithoutDrafts() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val tools = EtaKwgtTools("kwgt:41", { args, bytes ->
            assertNull(bytes)
            calls += args
            val result = when (args.firstOrNull()) {
                "capabilities" -> """{"remoteEditorRequired":false}"""
                "preview" -> """{"id":41,"previewStatus":"unavailable","pixelRevisionVerified":false}"""
                else -> error("unexpected bridge command")
            }
            Answer.Ok(Json.parseOrText(result))
        }, { error("read-only tools must not open a draft") })
        assertTrue(tools.specs.any { it.name == "kwgt_capabilities" })
        assertTrue(tools.specs.any { it.name == "kwgt_preview" })
        assertFalse(JSONObject(tools.execute("kwgt_capabilities", JSONObject()).text).getBoolean("remoteEditorRequired"))
        val preview = JSONObject(tools.execute("kwgt_preview", JSONObject().put("id", 41)).text)
        assertEquals("unavailable", preview.getString("previewStatus"))
        assertFalse(preview.getBoolean("pixelRevisionVerified"))
        assertTrue(tools.execute("kwgt_preview", JSONObject().put("id", 42)).isError)
        assertTrue(tools.execute("kwgt_preview", JSONObject().put("id", "41")).isError)
        assertTrue(tools.execute("kwgt_capabilities", JSONObject().put("id", 41)).isError)
        assertEquals(listOf(listOf("capabilities"), listOf("preview", "41")), calls)
    }

    @Test fun nativeAndArchAgentsCanFindTheSameInstalledReference() {
        assertTrue(ETA_AGENT_PROMPT.contains("kwgt_capabilities"))
        assertTrue(ETA_AGENT_PROMPT.contains("/root/.config/omalauncher/kwgt/CAPABILITIES.md"))
        assertTrue(ETA_AGENT_PROMPT.contains("kwgt_check, then kwgt_commit"))
        assertTrue(ETA_AGENT_PROMPT.contains("Compose by intent"))
        assertTrue(ETA_LOCAL_HOME_GUIDANCE.contains("omalauncher kwgt capabilities"))
        assertTrue(ETA_LOCAL_HOME_GUIDANCE.contains("omalauncher-kwgt-studio --profile graphite"))
        assertTrue(ETA_LOCAL_HOME_GUIDANCE.contains("~/.config/omalauncher/kwgt/CAPABILITIES.md"))
        assertTrue(ETA_LOCAL_HOME_GUIDANCE.contains("omalauncher-kwgt-wire <id> <face.owl> <signal-name>"))
        assertFalse(ETA_LOCAL_HOME_GUIDANCE.contains("omalauncher-kwgt-wire 160"))
        for (file in listOf("CAPABILITIES.md", "face-graphite.owl", "preset-graphite.json")) {
            assertTrue(file, File("src/main/assets/kwgt", file).length() > 0)
        }
        assertTrue(File("src/main/assets/kwgt/CAPABILITIES.md").readText().contains("## Compose by intent"))
    }
}
