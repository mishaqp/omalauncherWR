package dev.omalauncher.eta

import dev.omalauncher.bar.BarButton
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.widgets.BuildLimits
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
                    "accent/background ≥ 3:1", "radius 0..32", "borderWidth 0..3", "fontSize 12..22", "mono, sans, serif",
                    "height 48..88", "opacity 0..100", "blur 0..24", "none|fade|scale", "size 16..40",
                    "app:pick.camera", "image:@1")) {
                assertTrue(rule, rule in prompt)
            }
            val lines = prompt.lines()
            assertEquals(listOf("```oml-bar", "```"), lines.filter { it.startsWith("```") })
            assertEquals("```oml-bar", lines[lines.lastIndex - 2])
            val example = JSONObject(lines[lines.lastIndex - 1])
            val colors = listOf("background", "color", "muted", "accent", "border")
            assertEquals((colors + listOf("borderWidth", "radius", "fontSize", "font", "height", "opacity", "blur",
                "image", "agent", "mic", "eta", "animation", "left", "right")).toSet(), example.keys().asSequence().toSet())
            assertEquals(BarDesign(), EtaBarTemplate.parse(lines[lines.lastIndex - 1])?.design)
            for (name in colors) assertTrue(example.getString(name).matches(Regex("#[0-9A-F]{6}")))
            assertEquals(1, example.getInt("borderWidth"))
            assertEquals(22, example.getInt("radius"))
            assertEquals(16, example.getInt("fontSize"))
            assertEquals("sans", example.getString("font"))
            assertTrue(labels.getValue("eta_bar_request_history").isNotBlank())
        }
    }

    @Test fun cliAndApiShareAValidManualProposalWithoutLookingUpTheUsersApps() {
        val api = etaApiSystemPrompt(BuildLimits(readsTexts = false, readsCallLog = false, usesScreen = false))
        for (guide in listOf(api, ETA_CLI_BRIDGE, ETA_CODEX_INSTRUCTIONS)) {
            assertTrue("skip tools and files" in guide)
            val example = guide.substringAfter("```oml-bar").substringBefore("```").trim()
            val draft = requireNotNull(EtaBarTemplate.parse(example))
            assertEquals(mapOf("app:pick.camera" to "camera"), draft.aliases)
            assertFalse(draft.design.mic)
        }
    }

    @Test fun editableDraftPreservesTheCurrentLayoutWithoutSendingLocalIdentifiers() {
        val chat = "app:org.private.chat/.SecretActivity@72"
        val camera = "app:org.private.camera"
        val first = "b".repeat(64)
        val second = "e".repeat(64)
        val current = BarDesign(background = "#000000", height = 68, blur = 9, image = first, mic = false,
            left = listOf(BarButton("image:$first", chat, camera, 31)),
            right = listOf(BarButton(chat, chat), BarButton("image:$second", camera)))
        val request = etaBarRequestPrompt("Wish", "Keep my design.", current)
        for (privateValue in listOf("org.private", "SecretActivity", "@72", first, second)) {
            assertFalse(request.contains(privateValue))
        }
        val example = request.substringAfter("```oml-bar").substringBefore("```").trim()
        val draft = requireNotNull(EtaBarTemplate.parse(example))
        assertEquals(4, draft.pending(emptyMap(), emptySet()).size)
        val refs = draft.aliases.entries.associate { it.value to it.key }
        assertEquals(setOf("@1", "@2", "app1", "app2"), refs.keys)
        val choices = mapOf(refs.getValue("app1") to chat, refs.getValue("app2") to camera,
            refs.getValue("@1") to "image:$first", refs.getValue("@2") to "image:$second")
        assertEquals(current, draft.bind(choices))
    }

    @Test fun oldStylesAndCurrentProposalsShareOneStrictReader() {
        val old = BarDesign().encode()
        assertEquals(BarDesign(), EtaBarTemplate.parse(old)?.design)
        val chat = "app:com.openai.chatgpt"
        val tg = "app:org.telegram.messenger"
        val design = BarDesign(background = "#000000", mic = false, opacity = 50, animation = "scale",
            left = listOf(BarButton(chat, chat, "eta", 30)),
            right = listOf(BarButton(tg, tg), BarButton("camera", "app:pick.camera")))
        val draft = requireNotNull(EtaBarTemplate.parse(design.encode()))
        assertEquals(design, draft.design)
        assertEquals(listOf("app:pick.camera"), draft.pending(emptyMap(), emptySet()))
        val camera = "app:example.camera/.Camera@17"
        val choices = mapOf("app:pick.camera" to camera)
        assertEquals(listOf(tg, "app:pick.camera"), draft.pending(choices, setOf(tg, camera)))
        assertTrue(draft.pending(choices, emptySet()).isEmpty())
        val result = draft.bind(choices)
        assertEquals(camera, result.right.last().tap)
        assertEquals(design.left, result.left)
        assertEquals(result, BarDesign.parse(result.encode()))
    }

    @Test fun choicesStayLocalAndReplaceOnlyExactReferencesAcrossTheWholeProposal() {
        val proposal = BarDesign().encode().dropLast(1) +
            ""","image":"@1","left":[{"icon":"image:@1","tap":"app:pick.chat","hold":"app:pick.chat2"}],""" +
            """"right":[{"icon":"app:pick.chat","tap":"app:pick.chat","hold":"app:pick.chat2"}]}"""
        val draft = requireNotNull(EtaBarTemplate.parse(proposal))
        assertEquals(3, draft.pending(emptyMap(), emptySet()).size)
        val image = "a".repeat(64)
        val first = "app:org.example/.MainActivity@3"
        val second = "app:org.example/.MainActivity"
        val choices = mapOf("image:${draft.design.image}" to "image:$image",
            "app:pick.chat" to first, "app:pick.chat2" to second)
        val result = draft.bind(choices)
        assertEquals(image, result.image)
        assertEquals(BarButton("image:$image", first, second), result.left.single())
        assertEquals(BarButton(first, first, second), result.right.single())
        assertTrue(draft.pending(choices, emptySet()).isEmpty())
        assertEquals(listOf("image:${draft.design.image}"), draft.pending(choices, setOf("image:$image")))
        assertFalse(draft.design.encode().contains("org.example"))
        assertFalse(draft.design.encode().contains(image))
        assertEquals(result, BarDesign.parse(result.encode()))
    }

    @Test fun aliasesCannotIntroduceActionsPathsOrInvalidJson() {
        val base = BarDesign().encode().dropLast(1)
        for (field in listOf(
            """"image":"@0"""", """"image":"@8"""", """"image":"@1","image":"@2"""",
            """"image":"@1/../path"""", """"image":"file:///tmp/icon.png"""", """"image":"https://example.org"""",
            """"left":[{"icon":"image:@2","tap":"@1"}]""", """"left":[{"icon":"@1","tap":"eta"}]""",
            """"left":[{"icon":"star","tap":"app:pick.bad;cmd"}]""", """"right":[{"icon":"camera","tap":"exec"}]""",
        )) assertNull(field, EtaBarTemplate.parse("$base,$field}"))
        assertNull(EtaBarTemplate.parse(" ".repeat(4096) + base + "}"))
    }
}
