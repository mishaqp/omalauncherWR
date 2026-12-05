package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaCompactInteractionTest {
    @Test fun recentImagesKeepTheirTypeInDisplayHistoryWithoutProviderPayloads() {
        val source = EtaMessage("user", "Посмотри", providerMessage = "private payload",
            attachmentNames = listOf("home.jpg", "readme.txt"), imageAttachmentNames = listOf("home.jpg"))
        val visible = etaDisplayHistory(listOf(source)).single()
        assertEquals(listOf("home.jpg"), visible.imageAttachmentNames)
        assertEquals(source.attachmentNames, visible.attachmentNames)
        assertNull(visible.providerMessage)
    }

    @Test fun questionsDoNotTurnToolApprovalsIntoAnswers() {
        val genuine = qwenQuestionTool()
        val question = checkNotNull(etaQwenQuestionnaire(genuine))
        assertEquals("Что изменить?", question.questions.single().text)
        assertEquals(listOf("Плеер", "Ничего"), question.questions.single().options.map(EtaQuestionOption::label))
        assertEquals("Плеер", question.answers(mapOf(0 to "Плеер"))?.getString("0"))
        assertNull(question.answers(emptyMap()))
        assertNull(question.answers(mapOf(1 to "Плеер")))
        assertNull(question.answers(mapOf(0 to "")))
        assertNull(etaQwenQuestionnaire(JSONObject(genuine.toString()).put("kind", "execute")))
        assertNull(etaQwenQuestionnaire(JSONObject(genuine.toString()).put("_meta", JSONObject().put("toolName", "run_shell_command"))))
        assertNull(etaQwenQuestionnaire(JSONObject(genuine.toString()).apply { getJSONObject("rawInput").put("command", "pwd") }))
        assertNotNull(etaQwenQuestionnaire(JSONObject(genuine.toString()).apply { remove("_meta"); put("kind", "other") }))
        assertNull(etaQwenQuestionnaire(JSONObject(genuine.toString()).apply { remove("rawInput"); remove("_meta") }))
    }

    @Test fun aFocusPinChangesTheAgentRouteWithoutChangingTheOriginalChatKey() {
        val opened = EtaLaunchContext(EtaEntryOrigin.Home, "amber-face.owl", "main", -1)
        val pin = EtaChatFocus("kwgt:172", "main", -2)
        assertEquals(pin, EtaChatFocus.decode(pin.encode()))
        assertEquals("kwgt:172", pin.apply(opened).target)
        assertEquals(-2, pin.apply(opened).page)
        assertEquals("amber-face.owl", opened.target)
        assertEquals(EtaLaunchContext.Settings, EtaChatFocus.Current.apply(opened))
        assertNull(EtaChatFocus.decode("""{"target":"../../private.owl","screen":"main","page":1}"""))
        assertNull(EtaChatFocus.decode("""{"target":"kwgt:172","screen":"missing","page":1}"""))
    }

    @Test fun quickQwenReviewDoesNotUseTheOrdinaryFullAccessInvocation() {
        val normal = etaConsoleArguments(EtaConsoleAgent.Qwen, visualOnly = false)
        assertEquals(listOf("qwen", "--acp"), normal)
        val visual = etaConsoleArguments(EtaConsoleAgent.Qwen, visualOnly = true)
        assertTrue(visual.contains("--core-tools=__omalauncher_visual_no_tools__"))
        assertTrue(visual.contains("--allowed-mcp-server-names=__omalauncher_visual_no_servers__"))
        assertFalse(visual.any { "yolo" in it })
    }
}

internal fun qwenQuestionTool(): JSONObject = JSONObject()
    .put("toolCallId", "ask-user-42").put("title", "Ask user 1 question").put("kind", "think")
    .put("_meta", JSONObject().put("toolName", "ask_user_question").put("qwenInteractionKind", "user_question"))
    .put("rawInput", JSONObject().put("questions", JSONArray().put(JSONObject()
        .put("question", "Что изменить?").put("header", "Сукуна").put("multiSelect", false)
        .put("options", JSONArray().put(JSONObject().put("label", "Плеер").put("description", "Вписать в оформление"))
            .put(JSONObject().put("label", "Ничего").put("description", "Оставить как есть"))))))
