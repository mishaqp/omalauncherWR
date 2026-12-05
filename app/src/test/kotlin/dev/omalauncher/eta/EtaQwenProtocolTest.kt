package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaQwenProtocolTest {
    private val id = "89beefb0-1bc1-4abd-a93a-e900e933a033"
    private val calls = mutableListOf<JSONObject>()
    private val protocol = EtaQwenProtocol { calls += JSONObject(it) }

    @Test fun streamsOnlyTheActiveSessionAndKeepsLauncherContext() {
        open()
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id)), opened())
        protocol.turn("Проверь виджет", listOf(EtaAttachment.Text("note.owl", "Text { size 24 }")))
        val turn = calls.last().getJSONObject("params")
        val prompt = turn.getJSONArray("prompt").getJSONObject(0).getString("text")
        assertTrue(prompt.contains("current widget 157"))
        assertTrue(prompt.contains("Проверь виджет"))
        assertTrue(prompt.contains("note.owl"))
        assertFalse(protocol.steer("receipt", "unused"))
        assertEquals(emptyList<EtaLocalCodexEvent>(), chunk("other", "другой чат"))
        assertEquals(listOf(EtaLocalCodexEvent.Text("Ответ")), chunk(id, "Ответ"))
        assertEquals(listOf(EtaLocalCodexEvent.Done("Ответ")), reply("""{"stopReason":"end_turn"}"""))
    }

    @Test fun asksForOneTimePermissionAndCancelsTheSameSession() {
        open()
        opened()
        protocol.turn("update own widget", emptyList())
        val event = protocol.read("""{
            "jsonrpc":"2.0","id":"p1","method":"session/request_permission","params":{
                "sessionId":"$id","toolCall":{"title":"List files","kind":"execute","rawInput":{"command":"ls"}},
                "options":[{"optionId":"always","kind":"allow_always"},{"optionId":"once","kind":"allow_once"}]
            }
        }""").single() as EtaLocalCodexEvent.Approval
        assertTrue(event.detail.contains("ls"))
        assertTrue(protocol.answer(event.id, true))
        assertEquals("once", calls.last().getJSONObject("result").getJSONObject("outcome").getString("optionId"))
        protocol.interrupt()
        assertEquals("session/cancel", calls.last().getString("method"))
        assertEquals(id, calls.last().getJSONObject("params").getString("sessionId"))
    }

    @Test fun enablesFullModeOnlyWhenExplicitAndAdvertised() {
        open(full = true)
        assertEquals(emptyList<EtaLocalCodexEvent>(), opened(mode = "default"))
        val request = calls.last()
        assertEquals("session/set_mode", request.getString("method"))
        assertEquals("yolo", request.getJSONObject("params").getString("modeId"))
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id)), reply("{}"))
    }

    @Test fun itsQuestionIsAnsweredInTheSameRequestWithNoGenericApproval() {
        open(full = true)
        opened(mode = "default")
        reply("{}")
        protocol.turn("Предложи идеи", emptyList())
        val request = JSONObject().put("jsonrpc", "2.0").put("id", "ask42").put("method", "session/request_permission")
            .put("params", JSONObject().put("sessionId", id).put("toolCall", qwenQuestionTool())
                .put("options", JSONArray().put(JSONObject().put("optionId", "proceed_once").put("kind", "allow_once"))
                    .put(JSONObject().put("optionId", "cancel").put("kind", "reject_once"))))
        val size = calls.size
        val question = protocol.read(request.toString()).single() as EtaLocalCodexEvent.Approval
        assertNotNull(question.question)
        assertFalse(protocol.answer(question.id, true))
        assertEquals(size, calls.size)
        assertTrue(protocol.answerQuestion(question.id, mapOf(0 to "Плеер")))
        val result = calls.last().getJSONObject("result")
        assertEquals("proceed_once", result.getJSONObject("outcome").getString("optionId"))
        assertEquals("Плеер", result.getJSONObject("answers").getString("0"))
        assertFalse(protocol.answerQuestion(question.id, mapOf(0 to "Ничего")))
    }

    @Test fun resumesWithoutSilentlyCreatingANewThreadOrInheritingFullMode() {
        open(resume = id)
        assertEquals("session/load", calls.last().getString("method"))
        assertEquals(emptyList<EtaLocalCodexEvent>(), opened(mode = "yolo"))
        assertEquals("default", calls.last().getJSONObject("params").getString("modeId"))
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id)), reply("{}"))

        val writes = mutableListOf<String>()
        val noResume = EtaQwenProtocol { writes += it }
        noResume.open(id, "/root", "", false, false)
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed")), noResume.read(
            """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":false}}}""",
        ))
        assertEquals(1, writes.size)
    }

    @Test fun keepsTheExistingCommandGuardAndUsesTheInstalledQwen() {
        val shell = etaLockedAgentCommand(id, "/root/My Folder", EtaConsoleAgent.Qwen, listOf("qwen", "--acp"))
        assertTrue(shell.contains("command -v qwen"))
        assertTrue(shell.contains("'qwen' '--acp'"))
        assertTrue(shell.contains("'/root/My Folder'"))
        assertTrue(etaConsoleTerminalCommand(id, null, EtaConsoleAgent.Qwen, id).contains("'--resume' '$id'"))
    }

    @Test fun verifiedCaptureCommandExposesItsReceiptToChatCards() {
        open()
        opened()
        protocol.turn("Проверь виджет", emptyList())
        val start = JSONObject().put("sessionUpdate", "tool_call").put("toolCallId", "capture-1")
            .put("kind", "execute").put("title", "omalauncher kwgt capture 172 --series").put("status", "in_progress")
        val complete = JSONObject().put("sessionUpdate", "tool_call_update").put("toolCallId", "capture-1").put("status", "completed")
            .put("content", JSONArray().put(JSONObject().put("type", "content")
                .put("content", JSONObject().put("type", "text").put("text", "Output:\n${captureReceipt("808")}\n"))))
        fun event(update: JSONObject) = protocol.read(JSONObject().put("jsonrpc", "2.0").put("method", "session/update")
            .put("params", JSONObject().put("sessionId", id).put("update", update)).toString()).single() as EtaLocalCodexEvent.Activity
        assertEquals(null, event(start).capture)
        assertEquals(172, event(complete).capture?.id)
    }

    private fun open(resume: String? = null, full: Boolean = false) {
        protocol.open(resume, "/root", "current widget 157", false, full)
        assertEquals("initialize", calls.last().getString("method"))
        assertEquals(emptyList<EtaLocalCodexEvent>(), reply(
            """{"protocolVersion":1,"agentCapabilities":{"loadSession":true,"promptCapabilities":{"image":true}}}""",
        ))
    }

    private fun opened(mode: String? = null): List<EtaLocalCodexEvent> {
        val state = if (mode == null) "" else ""","modes":{"currentModeId":"$mode","availableModes":[{"id":"default"},{"id":"yolo"}]}"""
        return reply("""{"sessionId":"$id"$state}""")
    }

    private fun reply(result: String) = protocol.read(
        """{"jsonrpc":"2.0","id":${calls.last().getInt("id")},"result":$result}""",
    )

    private fun chunk(session: String, text: String) = protocol.read(
        """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"$session",
            "update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"$text"}}}}""",
    )
}
