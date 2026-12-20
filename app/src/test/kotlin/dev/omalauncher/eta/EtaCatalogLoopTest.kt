package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentLoop
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaCatalogLoopTest {
    @Test fun onlyCallsLoadedToolsAndNeverForwardsTheInternalCatalogOrPrivateUsage() = runBlocking {
        val executed = mutableListOf<String>()
        val tools = object : EtaTools {
            override val specs = listOf("arch_read_file", "owl_list", "android_screen_read", "launcher_state")
                .map { EtaToolSpec(it, it, JSONObject()) }
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                executed.add(name)
                return EtaToolResult("done")
            }
        }
        fun call(name: String, id: Int, args: String) = JSONObject().put("type", "function").put("id", "call-$id")
            .put("function", JSONObject().put("name", name).put("arguments", args))
        val usage = mutableListOf<EtaTokenBreakdown>()
        val control = EtaApiControl(onBreakdown = { usage.add(it) })
        val context = JSONArray().put(JSONObject().put("role", "user").put("content", "hi"))
        val result = AgentLoop(context, tools, EtaProviderId.OPENAI, { step, input, offered ->
            val names = (0 until offered.length()).map { offered.getJSONObject(it).getJSONObject("function").getString("name") }
            assertTrue("launcher_state" in names && "android_screen_read" !in names && "arch_read_file" !in names)
            assertFalse(input.toString().contains(ETA_USAGE))
            val response = JSONObject().put("role", "assistant").put("content", "").put("finish_reason", "tool_calls")
            when (step) {
                1 -> {
                    assertTrue(ETA_LOAD_TOOLS in names && "owl_list" !in names)
                    response.put("tool_calls", JSONArray().put(call(ETA_LOAD_TOOLS, 1, """{"groups":["owl"]}"""))
                        .put(call("owl_list", 2, "{}")))
                }
                2 -> {
                    assertTrue("owl_list" in names)
                    assertTrue(input.toString().contains("TOOL_NOT_AVAILABLE"))
                    assertTrue(executed.isEmpty())
                    response.put("tool_calls", JSONArray().put(call("owl_list", 3, "{}")))
                }
                else -> response.put("finish_reason", "stop").put("content", "ok")
            }
            response.put(ETA_TOKENS, 20).put(ETA_USAGE, EtaTokenBreakdown(18, 2, 8).encode())
        }, {}, {}, control = control, userPrompt = "hi").run()
        assertEquals("ok", result)
        assertEquals(listOf("owl_list"), executed)
        assertEquals(3, usage.size)
    }

    @Test fun declinedRecallIsNotRequestedAgainInTheBatchOrWithRephrasedQueries() = runBlocking {
        var requests = 0
        val tools = object : EtaTools {
            override val specs = listOf(etaRecallSpec)
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                requests++
                return etaError("Declined")
            }
        }
        fun call(id: Int) = JSONObject().put("type", "function").put("id", "call-$id")
            .put("function", JSONObject().put("name", ETA_RECALL).put("arguments", """{"query":"try $id"}"""))
        val context = JSONArray().put(JSONObject().put("role", "user").put("content", "Recall"))
        AgentLoop(context, tools, EtaProviderId.OPENAI, { step, _, offered ->
            assertEquals(step == 1, (0 until offered.length()).any {
                offered.getJSONObject(it).getJSONObject("function").getString("name") == ETA_RECALL
            })
            val response = JSONObject().put("role", "assistant").put("content", "").put("finish_reason", "tool_calls")
            when (step) {
                1 -> response.put("tool_calls", JSONArray().put(call(1)).put(call(2)))
                2 -> response.put("tool_calls", JSONArray().put(call(3)))
                else -> response.put("finish_reason", "stop").put("content", "ok")
            }
        }, {}, {}, control = EtaApiControl(), userPrompt = "Recall").run()
        assertEquals(1, requests)
    }
}
