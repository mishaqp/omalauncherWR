package dev.omalauncher.eta

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaBarRequestTest {
    @Test fun anEditableRequestKeepsOnlyTheRecipientAndNeverQueuesASend() {
        val profile = EtaConfig("secret", "model").conversationKey
        val seed = etaBarRequestSeed("prompt", profile, null)
        assertEquals(EtaChatSeed(profileKey = profile, restoreLegacyDraft = false, initialDraft = EtaDraft("prompt")), seed)
        assertTrue(seed.initialDraft!!.messageQueue.isEmpty())
        val settings = EtaConsoleSettings("chosen-model", "high")
        val local = etaBarRequestSeed("prompt", profile, EtaConsoleAgent.Codex, settings)
        assertEquals(seed.copy(profileKey = null, localChat = EtaLocalChat(agent = EtaConsoleAgent.Codex, settings = settings)), local)
    }

    @Test fun restoringAnOpenedRequestDoesNotReinsertAClearedPromptOrSelectAnotherAgent() {
        val seed = etaBarRequestSeed(null, "unrelated", EtaConsoleAgent.Qwen)
        assertEquals(EtaChatSeed(restoreLegacyDraft = false), seed)
    }

    @Test fun everyLanguageStartsWithASpaceForTheWishAndShowsTheSameStrictExample() {
        val res = File("src/main/res")
        val dirs = res.listFiles()!!.filter { File(it, "strings_eta_chat.xml").isFile }
        assertTrue(dirs.any { it.name == "values-ru" })
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        for (dir in dirs) {
            val strings = parser.parse(File(dir, "strings_eta_bar_request.xml")).getElementsByTagName("string")
            val labels = (0 until strings.length).associate { index ->
                val node = strings.item(index)
                node.attributes.getNamedItem("name").nodeValue to node.textContent
            }
            val wish = labels.getValue("eta_bar_request_wish")
            val prompt = etaBarRequestPrompt(wish, labels.getValue("eta_bar_request_instructions"))
            assertTrue(dir.name, prompt.startsWith(wish + " \n\n"))
            assertTrue(dir.name, prompt.etaPromptFits())
            for (rule in listOf("#RRGGBB", "color/background ≥ 4.5:1", "muted/background ≥ 3:1",
                    "accent/background ≥ 3:1", "radius 0..32", "borderWidth 0..3", "fontSize 12..22", "mono, sans, serif")) {
                assertTrue(rule, rule in prompt)
            }
            val lines = prompt.lines()
            assertEquals(listOf("```oml-bar", "```"), lines.filter { it.startsWith("```") })
            assertEquals("```oml-bar", lines[lines.lastIndex - 2])
            val example = JSONObject(lines[lines.lastIndex - 1])
            val colors = listOf("background", "color", "muted", "accent", "border")
            assertEquals((colors + listOf("borderWidth", "radius", "fontSize", "font")).toSet(), example.keys().asSequence().toSet())
            for (name in colors) assertTrue(example.getString(name).matches(Regex("#[0-9A-F]{6}")))
            assertEquals(1, example.getInt("borderWidth"))
            assertEquals(22, example.getInt("radius"))
            assertEquals(16, example.getInt("fontSize"))
            assertEquals("sans", example.getString("font"))
            assertTrue(labels.getValue("eta_bar_request_history").isNotBlank())
        }
    }
}
