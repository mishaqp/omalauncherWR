package dev.omalauncher.eta

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaOpenCodeTest {
    private val id = "ses_1234567890abABCDEFGHIJKLMN"
    private val chat = "1737e80a-7285-49c7-aec9-485abc5adff1"
    private val agent = EtaConsoleAgent.OpenCode
    private val sent = mutableListOf<JSONObject>()
    private val protocol = EtaQwenProtocol { sent += JSONObject(it) }.apply { configureOpenCode() }
    private val capabilities = """{"protocolVersion":1,"agentCapabilities":{"loadSession":true,
        "promptCapabilities":{"image":true},"sessionCapabilities":{"resume":{}}}}"""

    private fun reply(result: String) = protocol.read(
        """{"jsonrpc":"2.0","id":${sent.last().getInt("id")},"result":$result}""",
    )

    private fun permission(session: String) = protocol.read("""
        {"jsonrpc":"2.0","id":"p","method":"session/request_permission","params":{
        "sessionId":"$session","toolCall":{"title":"Update config","kind":"edit","rawInput":{"path":"config.toml"}},
        "options":[{"optionId":"always","kind":"allow_always"},{"optionId":"once","kind":"allow_once"},
        {"optionId":"reject","kind":"reject_once"}]}}
    """)

    @Test fun sessionIdsDoNotCrossAgentsAndTerminalUsesAnExplicitSession() {
        assertTrue(agent.validThreadId(id))
        assertFalse(EtaConsoleAgent.Qwen.validThreadId(id))
        assertFalse(EtaConsoleAgent.Codex.validThreadId(id))
        for (invalid in listOf(chat, "ses_123", id + " ", id + ";", "ses_" + "Z".repeat(26))) {
            assertFalse(agent.validThreadId(invalid))
        }
        val saved = EtaLocalChat(id, agent)
        assertEquals(saved, decodeEtaLocalChat(encodeEtaLocalChat(saved)))
        assertTrue(etaConsoleTerminalCommand(chat, null, agent, id).contains("'opencode' '--session' '$id'"))
        assertEquals(listOf("opencode", "acp"), etaConsoleArguments(agent, false))
    }

    @Test fun unsupportedNoToolModesFailClosedAndDoNotExpandExternalBridge() {
        assertNull(etaArchAgent("opencode"))
        assertNull(etaArchRequest(chat, "opencode", "Prompt"))
        assertNull(decodeEtaWorkshopModel(JSONObject("""{"console":"opencode","label":"OpenCode"}""")))
        assertFalse(EtaAccessMode.ReadOnly.supportedBy(agent, true))
        val failure = assertThrows(EtaLocalCodexFailure::class.java) {
            etaConsoleArguments(agent, false, EtaAccessMode.ReadOnly)
        }
        assertEquals("permission_unavailable", failure.reason)
    }

    @Test fun openCodeOptionsAcceptModelAndEffort() {
        protocol.openOptions("/root", null)
        reply(capabilities)
        val options = reply("""{"sessionId":"$id","configOptions":[
            {"id":"model","category":"model","type":"select","currentValue":"vendor/model","options":[{"value":"vendor/model"}]},
            {"id":"effort","category":"thought_level","type":"select","currentValue":"default",
             "options":[{"value":"high"},{"value":"default"}]}]}""").single() as EtaLocalCodexEvent.Options
        assertTrue(options.catalogue.contains(EtaConsoleSettings("vendor/model", "high")))
        assertEquals(true, options.catalogue.imageInput)
    }

    @Test fun resumeAcceptsNoRepeatedIdAndFullApprovesOnlyOnceInThisSession() {
        protocol.configureAccess(EtaAccessMode.Arch)
        protocol.open(id, "/root", "", inheritApprovalOnResume = true, fullAccess = true)
        reply(capabilities)
        assertEquals("session/resume", sent.last().getString("method"))
        assertEquals(id, sent.last().getJSONObject("params").getString("sessionId"))
        assertEquals(EtaLocalCodexEvent.Ready(id), reply("""{"configOptions":[]}""").single())
        protocol.turn("Update the widget", emptyList())
        assertEquals(listOf("initialize", "session/resume", "session/prompt"), sent.map { it.getString("method") })
        assertTrue(permission(id).isEmpty())
        fun outcome() = sent.last().getJSONObject("result").getJSONObject("outcome")
        assertEquals("once", outcome().getString("optionId"))
        assertTrue(permission("other").isEmpty())
        assertEquals("cancelled", outcome().getString("outcome"))
    }

    @Test fun defaultUsesAcpPermissionsInsteadOfSwitchingToAQwenMode() {
        protocol.open(null, "/root", "")
        reply(capabilities)
        assertEquals(EtaLocalCodexEvent.Ready(id), reply("""{"sessionId":"$id"}""").single())
        protocol.turn("Update the widget", emptyList())
        val request = permission(id).single() as EtaLocalCodexEvent.Approval
        assertTrue(protocol.answer(request.id, false))
        val outcome = sent.last().getJSONObject("result").getJSONObject("outcome")
        assertEquals("reject", outcome.getString("optionId"))
    }
}
