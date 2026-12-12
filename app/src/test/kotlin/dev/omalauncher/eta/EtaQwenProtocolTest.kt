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

    @Test fun sparseAcpCompletionsPreserveTheReadRangeAndNeverExportPaths() {
        open()
        opened()
        protocol.turn("Check the draft", emptyList())
        val trace = EtaRunTrace(100)
        for ((i, offset) in listOf(0, 100, 0).withIndex()) {
            val call = JSONObject().put("sessionUpdate", "tool_call").put("toolCallId", "private-$i")
                .put("status", "in_progress").put("kind", "read")
                .put("rawInput", JSONObject().put("path", "/root/private.owl").put("offset", offset))
            update(id, call).forEach { trace.record(it, 110L + 20 * i) }
            tool("tool_call_update", "private-$i", "completed").forEach { trace.record(it, 120L + 20 * i) }
        }
        val snap = trace.finish(180)
        assertEquals(listOf(0, 0, 1), snap.calls.map { it.repeats })
        assertEquals(30L, snap.toolsMs)
        assertFalse(snap.json().toString().contains("private"))
    }

    @Test fun archLinkImageAndTextUseAcpPromptBlocks() {
        val request = etaArchRequest(id, "qwen", "Describe", "screen.jpg", byteArrayOf(-1, -40, -1, -39), "a.txt", "file data")!!
        open()
        opened()
        protocol.turn(request.prompt, request.attachments)
        val prompt = calls.last().getJSONObject("params").getJSONArray("prompt")
        val blocks = (0 until prompt.length()).map(prompt::getJSONObject)
        val image = blocks.single { it.getString("type") == "image" }
        assertEquals("image/jpeg", image.getString("mimeType"))
        assertEquals("/9j/2Q==", image.getString("data"))
        assertTrue(blocks.any { it.optString("text").contains("file data") })
    }

    @Test fun archLinkDoesNotSendAQuestionWithoutTheImageWhenVisionIsUnavailable() {
        val request = etaArchRequest(id, "qwen", "Describe", "screen.jpg", byteArrayOf(-1, -40, -1, -39))!!
        open(vision = false)
        opened()
        val previousCount = calls.size
        val failure = runCatching { protocol.turn(request.prompt, request.attachments) }.exceptionOrNull() as EtaLocalCodexFailure
        assertEquals("images_not_supported", failure.reason)
        assertEquals(previousCount, calls.size)
    }

    @Test fun unsupportedImageIsRejectedBeforeChangingSessionSettings() {
        open(vision = false)
        reply(options("alpha", "medium"))
        val image = EtaAttachment.Image("screen.jpg", byteArrayOf(-1, -40, -1, -39))
        val failure = runCatching {
            protocol.configuredTurn("Describe", listOf(image), EtaConsoleSettings("beta", "high"))
        }.exceptionOrNull() as EtaLocalCodexFailure
        assertEquals("images_not_supported", failure.reason)
        assertEquals(listOf("initialize", "session/new"), calls.map { it.getString("method") })
        protocol.turn("Text only", emptyList())
        assertEquals("session/prompt", calls.last().getString("method"))
    }

    @Test fun aLargeQwenCatalogueKeepsTheActiveModelAndBoundsTheNumberOfChoices() {
        protocol.openOptions("/root", null)
        reply("""{"protocolVersion":1}""")
        val models = JSONArray((1..810).map { JSONObject().put("value", "model-$it") })
        val event = reply("""{"sessionId":"$id","configOptions":[
            {"id":"model","type":"select","currentValue":"model-160","options":$models}
        ]}""").single() as EtaLocalCodexEvent.Options
        assertTrue(event.catalogue.contains(EtaConsoleSettings("model-160")))
        assertEquals(800, event.catalogue.models.size)
    }

    @Test fun aLargeLegacyQwenCatalogueFindsTheActiveModelWithoutEnablingSwitching() {
        protocol.openOptions("/root", null)
        reply("""{"protocolVersion":1}""")
        val models = JSONArray((1..160).map { JSONObject().put("modelId", "model-$it") })
        val event = reply("""{"sessionId":"$id","models":{"currentModelId":"model-160","availableModels":$models}}""")
            .single() as EtaLocalCodexEvent.Options
        assertTrue(event.catalogue.contains(EtaConsoleSettings("model-160")))
        assertFalse(event.catalogue.allowModelSelection)
    }

    @Test fun aGroupedQwenModelAfterTheFirst128ChoicesCanBeSelectedBeforeSending() {
        open()
        val models = JSONArray((1..160).map { JSONObject().put("value", "model-$it") })
        fun options(current: String) = """{"sessionId":"$id","configOptions":[
            {"id":"model","type":"select","currentValue":"$current","options":[{"group":"cloud","options":$models}]}
        ]}"""
        reply(options("model-1"))
        protocol.configuredTurn("Hello", emptyList(), EtaConsoleSettings("model-160"))
        assertEquals("session/set_config_option", calls.last().getString("method"))
        assertEquals("model-160", calls.last().getJSONObject("params").getString("value"))
        assertTrue(reply(options("model-160")).isEmpty())
        assertEquals("session/prompt", calls.last().getString("method"))
    }

    @Test fun reasoningReceiptCannotRestartTheModelSelectionLoop() {
        open()
        reply(options("alpha", "medium"))
        protocol.configuredTurn("Hello", emptyList(), EtaConsoleSettings("beta", "high"))
        assertEquals("model", calls.last().getJSONObject("params").getString("configId"))
        assertTrue(reply(options("beta", "medium")).isEmpty())
        assertEquals("reasoning_effort", calls.last().getJSONObject("params").getString("configId"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("options_unavailable")), reply(options("alpha", "high")))
        assertEquals(4, calls.size)
    }

    @Test fun fastModeCannotSilentlyRevertTheRequestedReasoning() {
        open()
        reply(options("alpha", "high"))
        protocol.configuredTurn("Hello", emptyList(), EtaConsoleSettings("alpha", "high", "true"))
        assertEquals("fast_mode", calls.last().getJSONObject("params").getString("configId"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("options_unavailable")), reply(options("alpha", "medium", fast = true)))
        assertEquals(3, calls.size)
    }

    @Test fun resolvedDefaultReasoningSurvivesAChangeOfSpeedWithoutExtraRequests() {
        open()
        reply(options("alpha", "high"))
        protocol.configuredTurn("Hello", emptyList(), EtaConsoleSettings("alpha", "default", "true"))
        assertTrue(reply(options("alpha", "medium")).isEmpty())
        assertTrue(reply(options("alpha", "medium", fast = true)).isEmpty())
        assertEquals(listOf("reasoning_effort", "fast_mode"), calls.filter { it.getString("method") == "session/set_config_option" }
            .map { it.getJSONObject("params").getString("configId") })
        assertEquals("session/prompt", calls.last().getString("method"))
    }

    @Test fun streamsOnlyTheActiveSessionAndKeepsLauncherContext() {
        open()
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id, qwenOpen = EtaQwenSessionOpen.New)), opened())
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

    @Test fun tokenLimitKeepsTheStreamedAnswerWithoutReportingCompletion() {
        open()
        opened()
        protocol.turn("Continue the story", emptyList())
        assertEquals(listOf(EtaLocalCodexEvent.Text("First")), chunk(id, "First"))
        assertEquals(listOf(EtaLocalCodexEvent.Text(" line.")), chunk(id, " line."))
        assertEquals(listOf(EtaLocalCodexEvent.Limited("max_tokens", "First line.")),
            reply("""{"stopReason":"max_tokens"}"""))
        assertTrue(chunk(id, "late").isEmpty())
    }

    @Test fun realAcpPlanUpdatesBelongToTheirActiveSession() {
        open()
        opened()
        val plan = JSONObject("""{"sessionUpdate":"plan","entries":[
            {"content":"Read","priority":"high","status":"completed"},
            {"content":"Change","priority":"medium","status":"in_progress"},
            {"content":"Verify","priority":"medium","status":"pending"}]}""")
        assertTrue(update(id, plan).isEmpty())
        protocol.turn("Make a change", emptyList())
        assertTrue(update("other", plan).isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.PlanUpdated(listOf(
            EtaPlanStep("Read", EtaPlanStatus.Done), EtaPlanStep("Change", EtaPlanStatus.Active), EtaPlanStep("Verify", EtaPlanStatus.Pending),
        ))), update(id, plan))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("turn_failed")), reply("""{"stopReason":"failed"}"""))
        assertTrue(update(id, plan).isEmpty())
    }

    @Test fun turnRequestLimitIsReportedEvenWithoutText() {
        open()
        opened()
        protocol.turn("Check the draft", emptyList())
        assertEquals(listOf(EtaLocalCodexEvent.Limited("max_turn_requests", "")),
            reply("""{"stopReason":"max_turn_requests"}"""))
    }

    @Test fun interleavedAndLateToolUpdatesKeepTheirIdentityAndCompletedState() {
        open()
        opened()
        protocol.turn("Check two files", emptyList())
        val first = EtaLocalCodexEvent.Activity("commandExecution", "First", false, toolId = "tool-a")
        val second = EtaLocalCodexEvent.Activity("commandExecution", "Second", false, toolId = "tool-b")
        assertEquals(listOf(first), tool("tool_call", "tool-a", "pending", "execute", "First"))
        assertEquals(listOf(second), tool("tool_call", "tool-b", "in_progress", "execute", "Second"))
        assertTrue(tool("tool_call_update", "tool-a", "in_progress").isEmpty())
        assertTrue(tool("tool_call_update", "tool-a", "in_progress").isEmpty())
        assertEquals(listOf(second.copy(completed = true, failed = true)), tool("tool_call_update", "tool-b", "failed"))
        assertEquals(listOf(first.copy(completed = true, detail = "First result")),
            tool("tool_call_update", "tool-a", "completed", title = "First result"))
        assertTrue(tool("tool_call_update", "tool-b", "failed").isEmpty())
        assertTrue(tool("tool_call_update", "tool-a", "in_progress", title = "Stale progress").isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Activity("mcpToolCall", "tool-c", true, toolId = "tool-c")),
            tool("tool_call_update", "tool-c", "completed"))
        assertEquals(listOf(EtaLocalCodexEvent.Activity("fileChange", "Third", true, toolId = "tool-c")),
            tool("tool_call", "tool-c", "pending", "edit", "Third"))
    }

    @Test fun recoveryActivityUsesStructuredEditLocationsAndKeepsTerminalUpdatesDeduplicated() {
        open()
        opened()
        protocol.turn("Update both files", emptyList())
        fun metadata(type: String, status: String) = JSONObject().put("sessionUpdate", type)
            .put("toolCallId", "edit-1").put("status", status)
        val started = metadata("tool_call", "in_progress").put("kind", "edit").put("title", "Edit /not-evidence")
            .put("locations", JSONArray().put(JSONObject().put("path", "/root/alpha.txt")))
            .put("rawInput", JSONObject().put("path", "/raw-input"))
        val start = update(id, started).single() as EtaLocalCodexEvent.Activity
        assertEquals(listOf("/root/alpha.txt"), start.paths)
        assertTrue(update(id, started).isEmpty())
        val done = metadata("tool_call_update", "completed").put("content", JSONArray()
            .put(JSONObject().put("type", "diff").put("path", "/root/beta.txt").put("newText", "private bytes"))
            .put(JSONObject().put("type", "content").put("path", "/not-edit-metadata")))
        assertEquals(listOf(start.copy(completed = true, paths = listOf("/root/alpha.txt", "/root/beta.txt"))), update(id, done))
        assertTrue(update(id, done).isEmpty())
        assertTrue(update(id, metadata("tool_call_update", "in_progress").put("kind", "execute")).isEmpty())
        val command = update(id, JSONObject(started.toString()).put("toolCallId", "command").put("kind", "execute"))
            .single() as EtaLocalCodexEvent.Activity
        assertTrue(command.paths.isEmpty())
    }

    @Test fun identicalQwenFailuresUseTheInputFromTheStartAndOnlyCountEachCompletionOnce() {
        open()
        opened()
        protocol.turn("Check the draft", emptyList())
        chunk(id, "Checking")
        fun fail(toolId: String, command: String) : List<EtaLocalCodexEvent> {
            update(id, JSONObject().put("sessionUpdate", "tool_call").put("toolCallId", toolId)
                .put("status", "in_progress").put("kind", "execute").put("title", "Read")
                .put("rawInput", JSONObject().put("command", command)))
            val completion = JSONObject().put("sessionUpdate", "tool_call_update").put("toolCallId", toolId)
                .put("status", "failed").put("rawOutput", JSONObject().put("stderr", "not found"))
            return update(id, completion).also { assertTrue(update(id, completion).isEmpty()) }
        }
        repeat(5) { assertEquals(1, tool("tool_call", "no-input-$it", "failed", "execute", "Read").size) }
        repeat(3) { assertEquals(1, fail("alpha-$it", "cat alpha").size) }
        repeat(3) { assertEquals(1, fail("beta-$it", "cat beta").size) }
        tool("tool_call", "progress", "completed", "execute", "Read")
        repeat(3) { assertEquals(1, fail("retry-$it", "cat beta").size) }
        val stopped = fail("last", "cat beta")
        assertTrue((stopped.first() as EtaLocalCodexEvent.Activity).failed)
        assertEquals(EtaLocalCodexEvent.Limited("tool_loop", "Checking"), stopped.last())
        assertTrue(chunk(id, "late").isEmpty())
        protocol.interrupt()
        assertEquals("session/cancel", calls.last().getString("method"))
    }

    @Test fun clientAnswerLimitPreservesTheFullUnicodePrefixAndCanCancelTheTurn() {
        open()
        opened()
        protocol.turn("Write a story", emptyList())
        val prefix = "A".repeat(ETA_CONSOLE_ANSWER_LIMIT - 3)
        assertEquals(listOf(EtaLocalCodexEvent.Text(prefix)), chunk(id, prefix))
        assertEquals(listOf(EtaLocalCodexEvent.Text("BC"), EtaLocalCodexEvent.Limited("output_limit", prefix + "BC")),
            chunk(id, "BC😀 beyond"))
        assertTrue(chunk(id, "late").isEmpty())
        assertTrue(reply("""{"stopReason":"end_turn"}""").isEmpty())
        protocol.interrupt()
        assertEquals("session/cancel", calls.last().getString("method"))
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
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id, qwenOpen = EtaQwenSessionOpen.New)), reply("{}"))
    }

    @Test fun itsQuestionIsAnsweredInTheSameRequestWithNoGenericApproval() {
        open(full = true)
        opened(mode = "default")
        reply("{}")
        protocol.turn("Предложи идеи", emptyList())
        val promptId = calls.last().getInt("id")
        chunk(id, "Before. ")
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
        chunk(id, "After.")
        assertEquals(listOf(EtaLocalCodexEvent.Limited("max_tokens", "Before. After.", "After.")),
            protocol.read("""{"jsonrpc":"2.0","id":$promptId,"result":{"stopReason":"max_tokens"}}"""))
    }

    @Test fun resumesWithoutSilentlyCreatingANewThreadOrInheritingFullMode() {
        open(resume = id)
        assertEquals("session/load", calls.last().getString("method"))
        assertEquals(emptyList<EtaLocalCodexEvent>(), opened(mode = "yolo"))
        assertEquals("default", calls.last().getJSONObject("params").getString("modeId"))
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id, qwenOpen = EtaQwenSessionOpen.Load)), reply("{}"))

        val writes = mutableListOf<String>()
        val noResume = EtaQwenProtocol { writes += it }
        noResume.open(id, "/root", "", false, false)
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed")), noResume.read(
            """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":false}}}""",
        ))
        assertEquals(1, writes.size)
    }

    @Test fun advertisedResumeKeepsTheStoredSessionAndAppliesItsOptionsBeforePrompting() {
        openWithResumeCapability()
        assertEquals("session/resume", calls.last().getString("method"))
        val resume = calls.last().getJSONObject("params")
        assertEquals(id, resume.getString("sessionId"))
        assertEquals("/root", resume.getString("cwd"))
        assertEquals(0, resume.getJSONArray("mcpServers").length())
        assertTrue(reply("""{
            "modes":{"currentModeId":"yolo","availableModes":[{"id":"default"},{"id":"yolo"}]},
            "configOptions":[{"type":"select","id":"model","category":"model","currentValue":"qwen-a",
                "options":[{"value":"qwen-a","name":"Qwen A"},{"value":"qwen-b","name":"Qwen B"}]}]
        }""").isEmpty())
        assertEquals("session/set_mode", calls.last().getString("method"))
        assertEquals("default", calls.last().getJSONObject("params").getString("modeId"))
        assertEquals(id, calls.last().getJSONObject("params").getString("sessionId"))
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id, "qwen-a", EtaQwenSessionOpen.Resume)), reply("null"))
        protocol.configuredTurn("Continue", emptyList(), EtaConsoleSettings(model = "qwen-b"))
        assertEquals("session/set_config_option", calls.last().getString("method"))
        assertEquals("qwen-b", calls.last().getJSONObject("params").getString("value"))
        assertTrue(reply("""{"configOptions":[{"type":"select","id":"model","category":"model",
            "currentValue":"qwen-b","options":[{"value":"qwen-b","name":"Qwen B"}]}]}""").isEmpty())
        assertEquals("session/prompt", calls.last().getString("method"))
        assertEquals(id, calls.last().getJSONObject("params").getString("sessionId"))
    }

    @Test fun advertisedResumeWorksWithoutLegacyLoad() {
        openWithResumeCapability(load = false)
        assertEquals("session/resume", calls.last().getString("method"))
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id, qwenOpen = EtaQwenSessionOpen.Resume)), reply("{}"))
    }

    @Test fun preparingOnlyInitializesAndConsumesTheAdvertisedCapabilitiesWhenOpened() {
        protocol.prepare()
        assertFalse(protocol.prepared)
        assertTrue(reply("""{"protocolVersion":1,"agentCapabilities":{"loadSession":true,"sessionCapabilities":{"resume":{}}}}""").isEmpty())
        assertTrue(protocol.prepared)
        assertEquals(listOf("initialize"), calls.map { it.getString("method") })
        protocol.open(id, "/root", "current widget 157", false, false)
        assertFalse(protocol.prepared)
        assertEquals(listOf("initialize", "session/resume"), calls.map { it.getString("method") })
        assertEquals(id, calls.last().getJSONObject("params").getString("sessionId"))
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id, qwenOpen = EtaQwenSessionOpen.Resume)), reply("{}"))
        val failure = runCatching { protocol.turn("Photo", listOf(EtaAttachment.Image("test.jpg", byteArrayOf(1)))) }.exceptionOrNull()
        assertEquals("images_not_supported", (failure as EtaLocalCodexFailure).reason)
        assertFalse(protocol.promptSent)
    }

    @Test fun openDuringPreparationSharesInitializationAndNeverCreatesAReplacementSession() {
        protocol.prepare()
        protocol.open(id, "/root", "context")
        assertEquals(1, calls.size)
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed")), reply("""{"protocolVersion":1}"""))
        assertEquals(1, calls.size)
        assertFalse(protocol.prepared)
    }

    @Test fun reusingACompletedSessionKeepsRpcIdsAndResetsAllTurnState() {
        open()
        opened()
        protocol.turn("First", emptyList())
        val firstRequest = calls.last().getInt("id")
        chunk(id, "First answer")
        tool("tool_call", "same", "completed", "execute", "First tool")
        assertFalse(protocol.canReuse(id, "/root", false))
        reply("""{"stopReason":"end_turn"}""")
        assertFalse(protocol.canReuse("other", "/root", false))
        assertFalse(protocol.canReuse(id, "/root/other", false))
        assertFalse(protocol.canReuse(id, "/root", true))
        assertTrue(protocol.canReuse(id, "/root", false))
        assertEquals(EtaLocalCodexEvent.Ready(id, qwenOpen = EtaQwenSessionOpen.Reused), protocol.reuse("updated widget"))
        assertFalse(protocol.promptSent)
        assertFalse(protocol.canReuse(id, "/root", false))
        protocol.turn("Second", emptyList())
        assertTrue(protocol.promptSent)
        assertTrue(calls.last().getInt("id") > firstRequest)
        val text = calls.last().getJSONObject("params").getJSONArray("prompt").getJSONObject(0).getString("text")
        assertTrue(text.contains("updated widget"))
        assertFalse(text.contains("current widget 157"))
        assertTrue(protocol.read("""{"jsonrpc":"2.0","id":$firstRequest,"result":{"stopReason":"end_turn"}}""").isEmpty())
        val fresh = tool("tool_call", "same", "pending", "execute", "New tool").single() as EtaLocalCodexEvent.Activity
        assertEquals("New tool", fresh.detail)
        assertFalse(fresh.completed)
        chunk(id, "New answer")
        assertEquals(listOf(EtaLocalCodexEvent.Done("New answer")), reply("""{"stopReason":"end_turn"}"""))
        assertEquals(listOf("initialize", "session/new", "session/prompt", "session/prompt"), calls.map { it.getString("method") })
        assertFalse(protocol.canReuse(id, "/root", false))
    }

    @Test fun onlyTheActualPromptUsesTheTimedWrite() {
        val timed = mutableListOf<Int>()
        val client = EtaQwenProtocol({ rpc, line ->
            timed += rpc
            calls += JSONObject(line)
        }) { calls += JSONObject(it) }
        client.open(null, "/root", "")
        client.read("""{"jsonrpc":"2.0","id":${calls.last().getInt("id")},"result":{"protocolVersion":1}}""")
        client.read("""{"jsonrpc":"2.0","id":${calls.last().getInt("id")},"result":{"sessionId":"$id"}}""")
        client.turn("Task", emptyList())
        assertEquals(listOf(calls.last().getInt("id")), timed)
        assertEquals("session/prompt", calls.last().getString("method"))
    }

    @Test fun onlyScopedProgressCountsAndThoughtTextIsNeverExposed() {
        open()
        reply(options("alpha", "medium"))
        protocol.configuredTurn("Task", emptyList(), EtaConsoleSettings("beta"))
        assertFalse(protocol.promptSent)
        reply(options("beta", "medium"))
        assertTrue(protocol.promptSent)
        val before = protocol.progressSequence
        val thought = JSONObject("""{"sessionUpdate":"agent_thought_chunk","content":{"type":"text","text":"private"}}""")
        assertTrue(update("other", thought).isEmpty())
        assertTrue(protocol.read("qwen: connecting").isEmpty())
        assertTrue(update(id, JSONObject("""{"sessionUpdate":"unrecognized"}""")).isEmpty())
        assertEquals(before, protocol.progressSequence)
        assertTrue(update(id, thought).isEmpty())
        assertEquals(before + 1, protocol.progressSequence)
        chunk(id, "OK")
        assertEquals(before + 2, protocol.progressSequence)
        assertEquals(listOf(EtaLocalCodexEvent.Done("OK")), reply("""{"stopReason":"end_turn"}"""))
    }

    @Test fun aRunningToolExtendsTheDeadlineOnlyForFreshOutputEvenWhenItsCardIsUnchanged() {
        open()
        opened()
        protocol.turn("Check the project", emptyList())
        tool("tool_call", "cmd", "pending", "execute", "Check")
        val pending = protocol.progressSequence
        assertTrue(tool("tool_call_update", "cmd", "in_progress").isEmpty())
        val running = protocol.progressSequence
        assertEquals(pending + 1, running)
        fun output(text: String) = JSONObject().put("sessionUpdate", "tool_call_update").put("toolCallId", "cmd")
            .put("status", "in_progress").put("content", JSONArray().put(JSONObject().put("type", "content")
                .put("content", JSONObject().put("type", "text").put("text", text))))
        assertTrue(update("other", output("foreign")).isEmpty())
        assertTrue(update(id, output("  ")).isEmpty())
        assertEquals(running, protocol.progressSequence)
        assertTrue(update(id, output("private line 1")).isEmpty())
        assertTrue(update(id, output("private line 1")).isEmpty())
        assertTrue(tool("tool_call_update", "cmd", "in_progress").isEmpty())
        assertEquals(running + 1, protocol.progressSequence)
        assertTrue(update(id, output("private line 2")).isEmpty())
        assertEquals(running + 2, protocol.progressSequence)
        val raw = output("").put("rawOutput", JSONObject().put("stdout", "private line 3"))
        assertTrue(update(id, raw).isEmpty())
        assertTrue(update(id, raw).isEmpty())
        assertEquals(running + 3, protocol.progressSequence)
        tool("tool_call_update", "cmd", "completed")
        assertTrue(update(id, output("late")).isEmpty())
        assertEquals(running + 4, protocol.progressSequence)
        chunk(id, "Done")
        assertEquals(listOf(EtaLocalCodexEvent.Done("Done")), reply("""{"stopReason":"end_turn"}"""))
    }

    @Test fun repeatedPlansAndWhitespaceDoNotExtendTheDeadlineAndAReusedTurnStartsFresh() {
        open()
        opened()
        protocol.turn("Check the project", emptyList())
        val before = protocol.progressSequence
        val plan = JSONObject("""{"sessionUpdate":"plan","entries":[{"content":"Inspect","status":"in_progress"}]}""")
        repeat(5) { update(id, plan) }
        assertEquals(listOf(EtaLocalCodexEvent.Text(" ")), chunk(id, " "))
        assertEquals(before + 1, protocol.progressSequence)
        chunk(id, "Done")
        reply("""{"stopReason":"end_turn"}""")
        protocol.reuse("same project")
        protocol.turn("Check again", emptyList())
        update(id, plan)
        assertEquals(before + 3, protocol.progressSequence)
    }

    @Test fun anExplicitlyBlockedPromptIsNotASuccessfulOrReusableTurn() {
        open()
        opened()
        protocol.turn("First", emptyList())
        chunk(id, "Request blocked")
        assertEquals(listOf(EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.TurnRejected)),
            reply("""{"stopReason":"end_turn","_meta":{"qwen.promptBlocked":true}}"""))
        assertFalse(protocol.canReuse(id, "/root", false))
    }

    @Test fun aModeChangePreventsReusingThePreviousAccessDecision() {
        open()
        opened(mode = "default")
        protocol.turn("Task", emptyList())
        update(id, JSONObject("""{"sessionUpdate":"current_mode_update","currentModeId":"yolo"}"""))
        chunk(id, "OK")
        assertEquals(listOf(EtaLocalCodexEvent.Done("OK")), reply("""{"stopReason":"end_turn","_meta":{"qwen.promptBlocked":"true"}}"""))
        assertFalse(protocol.canReuse(id, "/root", false))
    }

    @Test fun cancelRejectsPendingPermissionsOnceAndIgnoresLateReplies() {
        open()
        opened()
        protocol.turn("Task", emptyList())
        val prompt = calls.last().getInt("id")
        val pending = requestPermission("ask", "pwd").single() as EtaLocalCodexEvent.Approval
        protocol.interrupt()
        assertEquals("cancelled", calls[calls.lastIndex - 1].getJSONObject("result").getJSONObject("outcome").getString("outcome"))
        assertEquals("session/cancel", calls.last().getString("method"))
        val count = calls.size
        protocol.interrupt()
        assertFalse(protocol.answer(pending.id, true))
        assertTrue(requestPermission("late", "pwd").isEmpty())
        assertTrue(chunk(id, "Late").isEmpty())
        assertTrue(protocol.read("""{"jsonrpc":"2.0","id":$prompt,"result":{"stopReason":"end_turn"}}""").isEmpty())
        assertEquals(count, calls.size)
        assertFalse(protocol.canReuse(id, "/root", false))
    }

    @Test fun ambiguousPermissionOptionsCannotTurnADenialIntoAnApproval() {
        open()
        opened()
        protocol.turn("Check", emptyList())
        val result = protocol.read("""{
            "jsonrpc":"2.0","id":"p1","method":"session/request_permission","params":{
                "sessionId":"$id","toolCall":{"title":"List files","kind":"execute","rawInput":{"command":"ls"}},
                "options":[{"optionId":"dup","kind":"allow_always"},{"optionId":"once","kind":"allow_once"},
                    {"optionId":"dup","kind":"reject_once"}]
            }
        }""")
        assertTrue(result.isEmpty())
        assertEquals("cancelled", calls.last().getJSONObject("result").getJSONObject("outcome").getString("outcome"))
    }

    @Test fun permissionsNeverShowAPartialOrHiddenCommandForApproval() {
        open()
        opened()
        protocol.turn("Task", emptyList())
        for (command in listOf("", "x".repeat(8192), "bad\rcommand", "bad\u202ecommand")) {
            assertTrue(requestPermission("unsafe", command).isEmpty())
            assertEquals("cancelled", calls.last().getJSONObject("result").getJSONObject("outcome").getString("outcome"))
        }
        val safe = requestPermission("ok", "pwd").single() as EtaLocalCodexEvent.Approval
        assertEquals("Execute\npwd", safe.detail)
    }

    private fun requestPermission(rpc: String, command: String) = protocol.read(JSONObject()
        .put("jsonrpc", "2.0").put("id", rpc).put("method", "session/request_permission")
        .put("params", JSONObject().put("sessionId", id)
            .put("toolCall", JSONObject().put("title", "Execute").put("kind", "execute").put("rawInput", JSONObject().put("command", command)))
            .put("options", JSONArray().put(JSONObject().put("optionId", "once").put("kind", "allow_once")))).toString())

    @Test fun leadingJsonWhitespaceDoesNotLoseAReply() {
        open()
        val request = calls.last().getInt("id")
        val response = """{"jsonrpc":"2.0","id":$request,"result":{"sessionId":"$id"}}"""
        assertTrue(protocol.read("qwen: $response").isEmpty())
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id, qwenOpen = EtaQwenSessionOpen.New)),
            protocol.read(" \t$response"))
    }

    @Test fun authenticationRequiredOnResumeIsDistinguishedFromAMissingSession() {
        openWithResumeCapability()
        val request = calls.last().getInt("id")
        val error = """{"code":-32000,"message":"Authentication required","data":{"authMethods":[{"id":"oauth"}]}}"""
        assertEquals(listOf(EtaLocalCodexEvent.Failed("authentication_required")),
            protocol.read("""{"jsonrpc":"2.0","id":$request,"error":$error}"""))
        assertEquals(listOf("initialize", "session/resume"), calls.map { it.getString("method") })
    }

    @Test fun genericServerErrorIsNotReportedAsAnAuthenticationFailure() {
        openWithResumeCapability()
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed")), rejectOpen(-32000))
    }

    @Test fun missingResumeMethodFallsBackToAdvertisedLoadOfTheSameStoredSession() {
        openWithResumeCapability()
        assertEquals("session/resume", calls.last().getString("method"))
        assertTrue(rejectOpen(-32601).isEmpty())
        assertEquals(listOf("initialize", "session/resume", "session/load"), calls.map { it.getString("method") })
        assertEquals(id, calls.last().getJSONObject("params").getString("sessionId"))
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id, qwenOpen = EtaQwenSessionOpen.Load)), reply("{}"))
        assertEquals(3, calls.size)
    }

    @Test fun aReplyForAnotherNumericIdCannotTriggerTheLoadFallback() {
        openWithResumeCapability()
        val request = calls.last().getInt("id")
        for (foreignId in listOf(request + 0.5, (1L shl 32) + request)) {
            val error = JSONObject().put("code", -32601).put("message", "Unknown method")
            val reply = JSONObject().put("jsonrpc", "2.0").put("id", foreignId).put("error", error)
            assertTrue(protocol.read(reply.toString()).isEmpty())
            assertEquals(listOf("initialize", "session/resume"), calls.map { it.getString("method") })
        }
        assertEquals(listOf(EtaLocalCodexEvent.Ready(id, qwenOpen = EtaQwenSessionOpen.Resume)), reply("{}"))
    }

    @Test fun rejectedResumeDoesNotReplayOrSilentlyOpenAnotherSession() {
        openWithResumeCapability()
        assertEquals("session/resume", calls.last().getString("method"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed")), rejectOpen(-32002))
        assertEquals(listOf("initialize", "session/resume"), calls.map { it.getString("method") })
    }

    @Test fun mismatchedSessionEchoCannotSwitchToAnotherSession() {
        openWithResumeCapability()
        assertEquals("session/resume", calls.last().getString("method"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed")),
            reply("""{"sessionId":"89beefb0-1bc1-4abd-a93a-e900e933a034"}"""))
        assertEquals(2, calls.size)
    }

    @Test fun missingResumeMethodCannotUseAnUnadvertisedLegacyLoad() {
        openWithResumeCapability(load = false)
        assertEquals("session/resume", calls.last().getString("method"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("resume_failed")), rejectOpen(-32601))
        assertEquals(2, calls.size)
    }

    @Test fun keepsTheExistingCommandGuardAndUsesTheInstalledQwen() {
        val shell = etaLockedAgentCommand(id, "/root/My Folder", EtaConsoleAgent.Qwen, listOf("qwen", "--acp"))
        assertTrue(shell.contains("command -v qwen"))
        assertTrue(shell.contains("'qwen' '--acp'"))
        assertTrue(shell.contains("'/root/My Folder'"))
        assertTrue(etaConsoleTerminalCommand(id, null, EtaConsoleAgent.Qwen, id).contains("'--resume' '$id'"))
    }

    private fun open(resume: String? = null, full: Boolean = false, vision: Boolean = true) {
        protocol.open(resume, "/root", "current widget 157", false, full)
        assertEquals("initialize", calls.last().getString("method"))
        assertEquals(emptyList<EtaLocalCodexEvent>(), reply(
            """{"protocolVersion":1,"agentCapabilities":{"loadSession":true,"promptCapabilities":{"image":$vision}}}""",
        ))
    }

    private fun openWithResumeCapability(load: Boolean = true) {
        protocol.open(id, "/root", "current widget 157", false, false)
        assertEquals("initialize", calls.last().getString("method"))
        assertTrue(reply("""{"protocolVersion":1,"agentCapabilities":{"loadSession":$load,
            "promptCapabilities":{"image":true},"sessionCapabilities":{"list":{},"resume":{}}}}""").isEmpty())
    }

    private fun rejectOpen(code: Int) = protocol.read(
        """{"jsonrpc":"2.0","id":${calls.last().getInt("id")},"error":{"code":$code,"message":"Session unavailable"}}""",
    )

    private fun opened(mode: String? = null): List<EtaLocalCodexEvent> {
        val state = if (mode == null) "" else ""","modes":{"currentModeId":"$mode","availableModes":[{"id":"default"},{"id":"yolo"}]}"""
        return reply("""{"sessionId":"$id"$state}""")
    }

    private fun options(model: String, effort: String, fast: Boolean = false) = """{"sessionId":"$id","configOptions":[
        {"id":"model","type":"select","currentValue":"$model","options":[{"value":"alpha"},{"value":"beta"}]},
        {"id":"reasoning_effort","type":"select","currentValue":"$effort",
            "options":[{"value":"medium"},{"value":"high"},{"value":"default"}]},
        {"id":"fast_mode","type":"boolean","currentValue":$fast}]}"""

    private fun reply(result: String) = protocol.read(
        """{"jsonrpc":"2.0","id":${calls.last().getInt("id")},"result":$result}""",
    )

    private fun chunk(session: String, text: String) = update(session, JSONObject().put("sessionUpdate", "agent_message_chunk")
        .put("content", JSONObject().put("type", "text").put("text", text)))

    private fun tool(type: String, toolId: String, status: String, kind: String? = null, title: String? = null) =
        update(id, JSONObject().put("sessionUpdate", type).put("toolCallId", toolId).put("status", status)
            .put("kind", kind).put("title", title))

    private fun update(session: String, fields: JSONObject) = protocol.read(JSONObject().put("jsonrpc", "2.0")
        .put("method", "session/update").put("params", JSONObject().put("sessionId", session).put("update", fields)).toString())
}
