package dev.omalauncher.eta

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAccessProtocolTest {
    private val chat = "4ad49f05-6dc9-4ad0-898f-129ed658f28e"
    private val wire = mutableListOf<JSONObject>()
    private val codex = EtaLocalCodexProtocol { wire += JSONObject(it) }
    private val qwen = EtaQwenProtocol { wire += JSONObject(it) }
    private fun lastParams() = wire.last().getJSONObject("params")
    private fun response(protocol: EtaConsoleProtocol, json: String) =
        protocol.read("""{"jsonrpc":"2.0","id":${wire.last().get("id")},"result":$json}""")

    private fun startCodex(mode: EtaAccessMode, resume: String? = null) {
        codex.configureAccess(mode)
        codex.open(resume, "/root", "", inheritApprovalOnResume = resume != null)
        response(codex, "{}")
    }

    private fun codexThread(approval: String = "never", details: String = """"ephemeral":true,"environments":[]""") =
        response(codex, """{"thread":{"id":"$chat",$details},"approvalPolicy":"$approval","approvalsReviewer":"user",
            "sandbox":{"type":"readOnly","networkAccess":false}}""")

    private fun startCodexTurn() {
        codex.turn("Analyse", emptyList())
        response(codex, """{"turn":{"id":"turn-1"}}""")
    }

    private fun command(id: String, cmd: String, extra: String = "") = codex.read("""
        {"method":"item/commandExecution/requestApproval","id":"$id","params":{
        "threadId":"$chat","turnId":"turn-1","itemId":"item-$id","command":${JSONObject.quote(cmd)}$extra}}
    """)

    @Test fun readOnlyCodexRequiresAnEphemeralThreadWithoutEnvironmentsAndDeclinesCommands() {
        startCodex(EtaAccessMode.ReadOnly)
        assertTrue(wire.first().getJSONObject("params").getJSONObject("capabilities").getBoolean("experimentalApi"))
        assertEquals("thread/start", wire.last().getString("method"))
        assertEquals("never", lastParams().getString("approvalPolicy"))
        assertEquals("read-only", lastParams().getString("sandbox"))
        assertTrue(lastParams().getBoolean("ephemeral"))
        assertEquals(0, lastParams().getJSONArray("environments").length())
        assertTrue(codexThread().single() is EtaLocalCodexEvent.Ready)
        startCodexTurn()
        assertEquals(0, lastParams().getJSONArray("environments").length())
        assertTrue(command("c", "pwd").isEmpty())
        assertEquals("decline", wire.last().getJSONObject("result").getString("decision"))
        val unexpected = codex.read("""{"method":"item/started","params":{"threadId":"$chat","turnId":"turn-1",
            "item":{"id":"write","type":"fileChange"}}}""")
        assertEquals(EtaLocalCodexEvent.Failed("permission_unavailable"), unexpected.single())
    }

    @Test fun legacyCodexIgnoringEnvironmentRestrictionsDoesNotReceiveThePrompt() {
        startCodex(EtaAccessMode.ReadOnly)
        assertEquals(EtaLocalCodexEvent.Failed("permission_unavailable"),
            codexThread(details = """"ephemeral":true""").single())
        assertFalse(codex.promptSent)
    }

    @Test fun codexAutoOverridesPreviousFullPermissionsAndChecksActualCommandOnly() {
        startCodex(EtaAccessMode.Auto, chat)
        assertEquals("thread/resume", wire.last().getString("method"))
        assertEquals("untrusted", lastParams().getString("approvalPolicy"))
        assertEquals("user", lastParams().getString("approvalsReviewer"))
        assertEquals("read-only", lastParams().getString("sandbox"))
        assertTrue(codexThread("untrusted", """"ephemeral":false""").single() is EtaLocalCodexEvent.Ready)
        startCodexTurn()
        assertTrue(command("a", "pwd").isEmpty())
        assertEquals("accept", wire.last().getJSONObject("result").getString("decision"))
        for ((i, cmd) in listOf("pwd; rm -f /tmp/f", "ls > file", "ls\ntouch file", "ls $(pwd)", "/tmp/ls", "cat ~/.ssh/id_rsa").withIndex()) {
            assertTrue(command("b$i", cmd).single() is EtaLocalCodexEvent.Approval)
        }
        assertTrue(command("more", "ls", ""","additionalPermissions":{"network":true}""").isEmpty())
        assertEquals("decline", wire.last().getJSONObject("result").getString("decision"))
    }

    @Test fun autoCannotInheritAnUnrestrictedThread() {
        startCodex(EtaAccessMode.Auto)
        assertEquals(EtaLocalCodexEvent.Failed("permission_unavailable"), codexThread("never").single())
    }

    private fun startQwen(mode: EtaAccessMode) {
        qwen.configureAccess(mode)
        qwen.open(null, "/root", "")
        response(qwen, """{"protocolVersion":1}""")
    }

    private fun qwenPermission(id: String, raw: JSONObject, details: String = "") = qwen.read("""
        {"jsonrpc":"2.0","id":"$id","method":"session/request_permission","params":{
        "sessionId":"$chat","toolCall":{"title":"List files","kind":"execute","rawInput":$raw$details},
        "options":[{"optionId":"always","kind":"allow_always"},{"optionId":"once","kind":"allow_once"},
        {"optionId":"no","kind":"reject_once"}]}}
    """)

    @Test fun qwenAutoResetsPermissiveModesAndAllowsOnlyAnUnambiguousOneTimeAction() {
        startQwen(EtaAccessMode.Auto)
        assertTrue(response(qwen, """{"sessionId":"$chat","modes":{"currentModeId":"auto-edit",
            "availableModes":[{"id":"default"}]}}""").isEmpty())
        assertEquals("default", lastParams().getString("modeId"))
        assertTrue(response(qwen, "{}").single() is EtaLocalCodexEvent.Ready)
        qwen.turn("Analyse", emptyList())
        val raw = JSONObject().put("command", "ls")
        assertTrue(qwenPermission("a", raw).isEmpty())
        assertEquals("once", wire.last().getJSONObject("result").getJSONObject("outcome").getString("optionId"))
        assertTrue(qwenPermission("ordinary", raw, ""","_meta":{"toolName":"run_shell_command"}""").isEmpty())
        assertTrue(qwenPermission("warn", raw, ""","content":[{"type":"warning"}]""").single() is EtaLocalCodexEvent.Approval)
        assertTrue(qwenPermission("foreign", raw, ""","_meta":{"toolName":"other"}""").single() is EtaLocalCodexEvent.Approval)
        assertTrue(qwenPermission("b", raw.put("other", "execute")).single() is EtaLocalCodexEvent.Approval)
        assertTrue(qwenPermission("c", JSONObject().put("command", "rm file")).single() is EtaLocalCodexEvent.Approval)
    }

    @Test fun missingQwenModeFailsClosedWhenReviewWasRequested() {
        startQwen(EtaAccessMode.Auto)
        assertEquals(EtaLocalCodexEvent.Failed("permission_unavailable"), response(qwen, """{"sessionId":"$chat"}""").single())
    }

    @Test fun qwenReadOnlyRejectsRequestsAndToolEvents() {
        startQwen(EtaAccessMode.ReadOnly)
        assertTrue(response(qwen, """{"sessionId":"$chat","modes":{"currentModeId":"default"}}""").single() is EtaLocalCodexEvent.Ready)
        qwen.turn("Analyse", emptyList())
        assertTrue(qwenPermission("a", JSONObject().put("command", "pwd")).isEmpty())
        assertEquals("no", wire.last().getJSONObject("result").getJSONObject("outcome").getString("optionId"))
        val event = qwen.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"$chat",
            "update":{"sessionUpdate":"tool_call","kind":"edit","toolCallId":"file"}}}""")
        assertEquals(EtaLocalCodexEvent.Failed("permission_unavailable"), event.single())
    }
}
