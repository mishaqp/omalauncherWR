package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.AgentLoop
import dev.omalauncher.eta.vendor.EtaRunLimitException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaRunBudgetTest {
    private class Replay(private val reply: (Int) -> JSONObject) {
        var rounds = 0
        val executed = mutableListOf<Int>()
        val checkpoints = mutableListOf<List<EtaMessage>>()
        val events = mutableListOf<EtaEvent>()
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "Work through this project"))

        private val tools = object : EtaTools {
            override val specs = listOf(EtaToolSpec("step", "one project step", JSONObject()))
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                val index = arguments.getInt("index")
                executed += index
                return EtaToolResult("done $index")
            }
        }

        suspend fun run() = AgentLoop(messages, tools, EtaProviderId.OPENROUTER,
            { _, _, _ -> reply(++rounds) }, checkpoints::add, events::add).run()
    }

    private fun batch(indices: IntRange): JSONObject {
        val calls = JSONArray()
        for (index in indices) calls.put(JSONObject().put("type", "function").put("id", "step-$index")
            .put("function", JSONObject().put("name", "step").put("arguments", JSONObject().put("index", index).toString())))
        return JSONObject().put("finish_reason", "tool_calls").put("tool_calls", calls)
    }

    private fun final() = JSONObject().put("finish_reason", "stop").put("content", "All checks passed")

    @Test fun supportsFifteenToolRoundsFollowedByVerifiedFinalReply() = runBlocking {
        val replay = Replay { if (it == 16) final() else batch(it..it) }
        assertEquals("All checks passed", replay.run())
        assertEquals((1..15).toList(), replay.executed)
        assertEquals(16, replay.rounds)
        assertEquals("All checks passed", replay.checkpoints.last().last().text)
    }

    @Test fun completesTwoFullBatchesAndStillAcceptsFinalText() = runBlocking {
        val replay = Replay { when (it) {
            1 -> batch(1..12)
            2 -> batch(13..24)
            else -> final()
        } }
        assertEquals("All checks passed", replay.run())
        assertEquals((1..24).toList(), replay.executed)
        assertEquals(3, replay.rounds)
    }

    @Test fun skipsEntireOversizeFinalBatchAndCheckpointsConfirmedAndSkippedOperations() = runBlocking {
        val replay = Replay { when (it) {
            1 -> batch(1..12)
            2 -> batch(13..23)
            3 -> batch(24..26)
            else -> error("no extra provider call allowed")
        } }
        val error = runCatching { replay.run() }.exceptionOrNull()
        assertTrue(error is EtaRunLimitException)
        assertEquals((1..23).toList(), replay.executed)
        assertEquals(3, replay.rounds)
        assertEquals(23, replay.events.filterIsInstance<EtaEvent.ToolStarted>().size)
        val rows = replay.checkpoints.last()
        val roundtrip = AgentConversationCodec.restore(rows, EtaProviderId.OPENROUTER)
        val results = roundtrip.filter { it.getString("role") == "tool" }.associateBy { it.getString("tool_call_id") }
        for (i in 1..23) assertTrue(JSONObject(results.getValue("step-$i").getString("content")).getBoolean("ok"))
        for (i in 24..26) {
            val result = JSONObject(results.getValue("step-$i").getString("content"))
            assertFalse(result.getBoolean("ok"))
            assertEquals("RUN_LIMIT", result.getString("code"))
        }
        assertEquals(23, replay.checkpoints.dropLast(1).last().count { it.role == "tool" })
    }

    @Test fun roundSixteenCannotMutateOrAskProviderAgain() = runBlocking {
        val replay = Replay { batch(it..it) }
        val error = runCatching { replay.run() }.exceptionOrNull()
        assertTrue(error is EtaRunLimitException)
        assertEquals(16, replay.rounds)
        assertEquals((1..15).toList(), replay.executed)
        assertEquals("RUN_LIMIT", JSONObject(replay.checkpoints.last().last().text).getString("code"))
    }

    @Test fun perResponseLimitAndDuplicateProtectionRemainIndependent() = runBlocking {
        val oversized = Replay { batch(1..13) }
        assertTrue(runCatching { oversized.run() }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(oversized.executed.isEmpty())
        val duplicate = Replay { batch(1..1) }
        val error = runCatching { duplicate.run() }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("repeated"))
        assertEquals(listOf(1), duplicate.executed)
        assertEquals(2, duplicate.rounds)
    }
}
