package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.AgentLoop
import dev.omalauncher.eta.vendor.EtaRunLimitException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaToolLoopGuardTest {
    private val attempted = mutableListOf<String>()
    private val events = mutableListOf<EtaEvent>()
    private var checkpoint = emptyList<EtaMessage>()
    private val read = "arch_read_file" to """{"path":"file","cwd":"/root"}"""
    private val write = "owl_write" to """{"file":"sample.owl","source":"source"}"""

    private suspend fun replay(
        vararg batches: List<Pair<String, String>>,
        result: (JSONObject) -> EtaToolResult = { EtaToolResult("not found", isError = true) },
    ): String {
        val tools = object : EtaTools {
            override val specs = listOf("arch_read_file", "owl_write").map { EtaToolSpec(it, it, JSONObject()) }
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                attempted += name
                return result(arguments)
            }
        }
        return AgentLoop(JSONArray(), tools, EtaProviderId.OPENROUTER, { round, _, _ ->
            val batch = batches.getOrNull(round - 1)
            if (batch == null) JSONObject().put("finish_reason", "stop").put("content", "Done")
            else JSONObject().put("finish_reason", "tool_calls").put("tool_calls", JSONArray(batch.mapIndexed { i, (name, args) ->
                JSONObject().put("id", "call-$round-$i").put("type", "function")
                    .put("function", JSONObject().put("name", name).put("arguments", args))
            }))
        }, { checkpoint = it }, events::add).run()
    }

    private fun results() = AgentConversationCodec.restore(checkpoint, EtaProviderId.OPENROUTER)
        .filter { it.optString("role") == "tool" }.map { JSONObject(it.getString("content")) }

    @Test fun reorderedArgumentsRedirectAfterTheSameErrorAndCloseAllSkippedCallsBeforeStopping() = runBlocking {
        val reordered = read.first to """{ "cwd": "/root", "path": "file" }"""
        val error = runCatching {
            replay(listOf(read), listOf(reordered), listOf(read), listOf(reordered, read))
        }.exceptionOrNull()
        assertTrue(error is EtaRunLimitException && error.toolLoop)
        assertEquals(listOf(read.first, read.first), attempted)
        assertEquals(2, events.filterIsInstance<EtaEvent.ToolStarted>().size)
        assertEquals(2, events.filterIsInstance<EtaEvent.ToolFinished>().size)
        val outcomes = results()
        assertEquals(5, outcomes.size)
        assertFalse(outcomes.first().has("hint"))
        assertTrue(outcomes[1].getString("hint").contains("read-only"))
        assertEquals("not found", outcomes[1].getString("result"))
        for (blocked in outcomes.drop(2)) assertEquals("TOOL_LOOP", blocked.getString("code"))
    }

    @Test fun blockedWriteDoesNotRunOrCreateASecondReceiptAndForcedInspectionAllowsRetry() = runBlocking {
        val force = read.first to """{"cwd":"/root","path":"file","forceRead":true}"""
        assertEquals("Done", replay(listOf(write, write), listOf(read, read), listOf(read, force), listOf(write)) {
            if (it.optBoolean("forceRead")) EtaToolResult("inspected") else EtaToolResult("failed", isError = true)
        })
        assertEquals(listOf(write.first, read.first, read.first, read.first, write.first), attempted)
        val starts = events.filterIsInstance<EtaEvent.ToolStarted>().filter { it.name == write.first }
        assertEquals(2, starts.size)
        assertTrue(starts.all { it.expectedWrite?.path?.endsWith("/widgets/sample.owl") == true })
        assertEquals(2, results().count { it.optString("code") == "TOOL_LOOP" })
    }

    @Test fun changingFailureOrSuccessfulPollNeverCountsAsARepeatedFailure() = runBlocking {
        assertEquals("Done", replay(*Array(8) { listOf(read) }) {
            EtaToolResult("check " + minOf(4, attempted.size), isError = attempted.size < 5)
        })
        assertEquals(8, attempted.size)
        assertFalse(results().any { it.has("hint") || it.has("code") })
    }
}
