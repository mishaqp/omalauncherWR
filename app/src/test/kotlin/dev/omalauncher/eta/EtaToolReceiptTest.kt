package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.AgentLoop
import dev.omalauncher.eta.vendor.etaProviderWindow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaToolReceiptTest {
    private val source = EtaProviderId.OPENAI
    private val question = EtaMessage("user", "Inspect")
    private val prompt = JSONObject().put("role", "user").put("content", question.text)
    private val write = """{"command":"append","cwd":"/root"}"""
    private val reordered = """{"cwd":"/root","command":"append"}"""
    private val done = JSONObject().put("content", "Done").put("finish_reason", "stop")
    private val invoked = mutableListOf<String>()
    private var checkpoint = emptyList<EtaMessage>()

    private fun call(id: String, tool: String, args: String) = JSONObject().put("id", id).put("type", "function")
        .put("function", JSONObject().put("name", tool).put("arguments", args))

    private fun reply(vararg calls: JSONObject) = JSONObject().put("finish_reason", "tool_calls").put("tool_calls", JSONArray(calls.toList()))

    private fun tools(result: (String, JSONObject) -> String) = object : EtaTools {
        override val specs = listOf("arch_read_file", "arch_run", "android_open_app").map { EtaToolSpec(it, it, JSONObject()) }
        override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
            invoked += name
            return EtaToolResult(result(name, arguments))
        }
    }

    private fun JSONArray.receipt(index: Int = length() - 1) = JSONObject(getJSONObject(index).getString("content"))

    @Test fun duplicateRootCommandWithDifferentTimeoutRunsOnlyOnce() = runBlocking {
        val tool = object : EtaTools {
            override val specs = listOf(EtaToolSpec(ANDROID_ROOT_RUN, "root", JSONObject()))
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                invoked += name
                return EtaToolResult("done")
            }
        }
        AgentLoop(JSONArray().put(prompt), tool, source, { round, input, _ ->
            when (round) {
                1 -> reply(call("a", ANDROID_ROOT_RUN, write))
                2 -> reply(call("b", ANDROID_ROOT_RUN, JSONObject(reordered).put("timeoutSeconds", 11).toString()))
                else -> {
                    assertEquals("ALREADY_EXECUTED", input.receipt().getString("code"))
                    done
                }
            }
        }, {}, {}).run()
        assertEquals(listOf(ANDROID_ROOT_RUN), invoked)
    }

    @Test fun oversizedBatchRetainsEveryPairAndLetsTheModelReadDetailsWithoutRerunning() = runBlocking {
        val batch = Array(30) { i -> call("read-$i", "arch_read_file", """{"path":"file$i"}""") }
        val tool = tools { _, args -> JSONObject().put("stdout", args.getString("path") + "x".repeat(8100) + "tail").toString() }
        var afterBatch = emptyList<EtaMessage>()
        AgentLoop(JSONArray().put(prompt), tool, source, { round, input, offered ->
            when (round) {
                1 -> reply(*batch)
                2 -> {
                    assertEquals(32, input.length())
                    assertSame(prompt, input.get(0))
                    assertTrue(input.toString().encodeToByteArray().size < 225 * 1024)
                    assertTrue(offered.toString().contains("eta_read_result"))
                    repeat(30) { index ->
                        val id = "read-$index"
                        assertEquals(id, input.getJSONObject(index + 2).getString("tool_call_id"))
                        val receipt = input.receipt(index + 2)
                        assertTrue(receipt.getBoolean("ok"))
                        assertTrue(receipt.getString("result").contains("file$index"))
                        assertEquals(id, receipt.getString("details"))
                    }
                    afterBatch = checkpoint
                    reply(call("detail", "eta_read_result", """{"id":"read-25","offset":8000}"""))
                }
                else -> {
                    assertTrue(input.receipt().getBoolean("ok"))
                    assertTrue(input.receipt().getJSONObject("result").getString("text").contains("tail"))
                    done
                }
            }
        }, { checkpoint = it }, {}).run()
        assertEquals(30, invoked.size)
        val restored = AgentConversationCodec.restore(retainEtaTranscript(listOf(question) + afterBatch), source)
        assertEquals(30, restored.count { it.optString("role") == "tool" })
        assertTrue(restored.last().getString("content").contains("file29"))
    }

    @Test fun freshIdsCannotReplaySuccessfulMutationsEvenAfterAnInspection() = runBlocking {
        AgentLoop(JSONArray().put(prompt), tools { _, _ -> "ok" }, source, { round, input, _ ->
            when (round) {
                1 -> reply(call("a", "arch_run", write), call("b", "android_open_app", "{}"))
                2 -> reply(call("c", "arch_read_file", "{}"))
                3 -> reply(call("d", "arch_run", reordered), call("e", "android_open_app", "{}"))
                else -> {
                    assertEquals("ALREADY_EXECUTED", input.receipt().getString("code"))
                    done
                }
            }
        }, { checkpoint = it }, {}).run()
        assertEquals(listOf("arch_run", "android_open_app", "arch_read_file"), invoked)
    }

    @Test fun exceptionAfterMutationAllowsInspectionButNoAutomaticRetry() = runBlocking {
        val tool = tools { name, _ -> if (name == "arch_run") error("failed after write") else "verified" }
        AgentLoop(JSONArray().put(prompt), tool, source, { round, input, _ ->
            when (round) {
                1 -> reply(call("a", "arch_run", write))
                2 -> reply(call("b", "arch_read_file", "{}"))
                3 -> reply(call("c", "arch_run", reordered))
                else -> {
                    assertEquals("OUTCOME_UNKNOWN", input.receipt().getString("code"))
                    done
                }
            }
        }, { checkpoint = it }, {}).run()
        assertEquals(listOf("arch_run", "arch_read_file"), invoked)
    }

    @Test fun interruptedBatchSurvivesProcessRestartWithNoReplayAndNoLostIdentification() = runBlocking {
        val batch = JSONObject().put("role", "assistant").put("tool_calls", JSONArray()
            .put(call("a", "arch_run", write)).put(call("b", "android_open_app", "{}")))
        val success = AgentConversationCodec.toolResultMessage("a", """{"ok":true,"result":"saved"}""")
        val archived = listOf(question) + listOf(batch, success).map { AgentConversationCodec.transcriptMessage(it, source) }
        val tool = tools { _, _ -> "checked" }
        AgentLoop(JSONArray().put(prompt), tool, source, { round, input, _ ->
            when (round) {
                1 -> reply(call("c", "arch_run", reordered), call("d", "android_open_app", "{}"),
                    call("e", "arch_read_file", "{}"))
                else -> {
                    assertEquals("ALREADY_EXECUTED", input.receipt(2).getString("code"))
                    assertEquals("OUTCOME_UNKNOWN", input.receipt(3).getString("code"))
                    assertTrue(input.receipt(4).getBoolean("ok"))
                    done
                }
            }
        }, { checkpoint = it }, {}, resumeHistory = archived).run()
        assertEquals(listOf("arch_read_file"), invoked)
        AgentLoop(JSONArray().put(prompt), tool, source, { round, _, _ ->
            if (round == 1) reply(call("f", "arch_run", reordered)) else done
        }, {}, {}).run()
        assertEquals(listOf("arch_read_file", "arch_run"), invoked)
    }

    @Test fun successfulActionCannotRepeatAfterAnOldBatchIsEvictedAndRestored() = runBlocking {
        val tool = tools { _, _ -> "ok" }
        AgentLoop(JSONArray().put(prompt), tool, source, { round, _, _ ->
            when {
                round == 1 -> reply(call("a", "arch_run", write))
                round < 90 -> reply(call("read-$round", "arch_read_file", """{"path":"file$round"}"""))
                else -> done
            }
        }, { checkpoint = it }, {}).run()
        assertFalse(checkpoint.any { it.providerMessage?.contains("append") == true })
        val restored = AgentConversationCodec.restore(checkpoint, source)
        assertFalse(restored.toString().contains("_eta_done"))
        AgentLoop(JSONArray().put(prompt), tool, source, { round, input, _ ->
            if (round == 1) reply(call("b", "arch_run", write)) else {
                assertEquals("ALREADY_EXECUTED", input.receipt().getString("code"))
                done
            }
        }, {}, {}, resumeHistory = checkpoint).run()
        assertEquals(1, invoked.count { it == "arch_run" })
    }

    @Test fun oversizedArgumentsYieldOnlyBoundedSameOriginDataAcrossRecovery() {
        val batch = JSONObject().put("role", "assistant")
        val calls = JSONArray()
        batch.put("tool_calls", calls)
        val rows = JSONArray().put(prompt).put(batch)
        val body = JSONObject().put("ok", true).put("result", "\n".repeat(3000)).toString()
        repeat(128) { i ->
            val id = "k".repeat(250) + i
            calls.put(call(id, "arch_run", JSONObject().put("command", "z".repeat(2800)).toString()))
            rows.put(AgentConversationCodec.toolResultMessage(id, body))
        }
        val compact = etaProviderWindow(rows)
        val archived = (0 until rows.length()).map { AgentConversationCodec.transcriptMessage(rows.getJSONObject(it), source) }
        val history = retainEtaTranscript(archived)
        val restored = AgentConversationCodec.restore(history, source)
        for (window in listOf(compact, JSONArray(restored))) {
            assertEquals(2, window.length())
            val digest = window.getJSONObject(1)
            assertEquals("assistant", digest.getString("role"))
            val receipts = JSONObject(digest.getString("content")).getJSONArray("tool_results")
            assertEquals(128, receipts.length())
            assertTrue(receipts.getJSONObject(127).getBoolean("ok"))
            assertTrue(window.toString().encodeToByteArray().size <= 224 * 1024)
        }
        assertFalse(AgentConversationCodec.restore(history, EtaProviderId.DEEPSEEK).toString().contains("tool_results"))
    }

    @Test fun changingTimeoutDoesNotAuthorizeRepeatingAnArchCommand() = runBlocking {
        val repeat = """{"command":"append","cwd":"/root","timeoutSeconds":2}"""
        AgentLoop(JSONArray().put(prompt), tools { _, _ -> "ok" }, source, { round, input, _ ->
            when (round) {
                1 -> reply(call("a", "arch_run", write))
                2 -> reply(call("b", "arch_run", repeat))
                else -> {
                    assertEquals("ALREADY_EXECUTED", input.receipt().getString("code"))
                    done
                }
            }
        }, {}, {}).run()
        assertEquals(listOf("arch_run"), invoked)
    }

    @Test fun ambiguousArchEffectsStayBlockedAfterReadAndProcessRestart() = runBlocking {
        for (scenario in listOf("arch_run", "arch_write_file", "timeout")) {
            val name = if (scenario == "timeout") "arch_run" else scenario
            val args = if (name == "arch_run") write else """{"path":"file","text":"saved"}"""
            var started = 0
            val arch = EtaArchTools({ true }, { started++; throw java.io.IOException("lost reply") }, {})
            val tool = object : EtaTools {
                override val specs = arch.specs
                override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                    if (name == "arch_read_file") return EtaToolResult("checked")
                    if (scenario != "timeout") return arch.execute(name, arguments)
                    started++
                    val timeout = JSONObject().put("timedOut", true).put("stdout", "x".repeat(70000))
                    return EtaToolResult(timeout.toString(), isError = true)
                }
            }
            AgentLoop(JSONArray().put(prompt), tool, source, { round, input, _ ->
                when (round) {
                    1 -> reply(call("a", name, args))
                    2 -> {
                        assertEquals("OUTCOME_UNKNOWN", input.receipt().getString("code"))
                        reply(call("b", "arch_read_file", "{}"))
                    }
                    3 -> reply(call("c", name, args))
                    else -> {
                        assertEquals("OUTCOME_UNKNOWN", input.receipt().getString("code"))
                        done
                    }
                }
            }, { checkpoint = it }, {}).run()
            val interrupted = checkpoint.take(4)
            AgentLoop(JSONArray().put(prompt), tool, source, { round, input, _ ->
                if (round == 1) reply(call("d", name, args)) else {
                    assertEquals("OUTCOME_UNKNOWN", input.receipt().getString("code"))
                    done
                }
            }, {}, {}, resumeHistory = interrupted).run()
            assertEquals(1, started)
        }
    }
}
