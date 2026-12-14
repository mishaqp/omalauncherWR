package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.AgentLoop
import dev.omalauncher.eta.vendor.EtaRunLimitException
import kotlinx.coroutines.CancellationException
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

        suspend fun run(provider: EtaProviderId = EtaProviderId.OPENROUTER) = AgentLoop(messages, tools, provider,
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

    @Test fun longTaskPassesOldRoundAndBatchLimitsAndCheckpointsEachCallOnce() = runBlocking {
        val replay = Replay { when (it) {
            1 -> batch(1..12)
            2 -> batch(13..23)
            3 -> batch(24..26)
            in 4..70 -> batch(it + 23..it + 23)
            else -> final()
        } }
        assertEquals("All checks passed", replay.run())
        assertEquals((1..93).toList(), replay.executed)
        assertEquals(93, replay.events.filterIsInstance<EtaEvent.ToolStarted>().size)
        val rows = replay.checkpoints.last()
        assertEquals(93, rows.count { it.role == "tool" })
        val restored = AgentConversationCodec.restore(rows, EtaProviderId.OPENROUTER)
        val completed = restored.filter { it.getString("role") == "tool" }
        assertEquals("step-93", completed.last().getString("tool_call_id"))
        assertTrue(completed.all { JSONObject(it.getString("content")).getBoolean("ok") })
    }

    @Test fun deepSeekCanFinishAllFourPreviouslyInterruptedSegmentsInOneRun() = runBlocking {
        val counts = listOf(24, 24, 21, 22, 8)
        val replay = Replay { round ->
            val start = counts.take(round - 1).sum() + 1
            if (round > counts.size) final() else batch(start until start + counts[round - 1])
        }
        assertEquals("All checks passed", replay.run(EtaProviderId.DEEPSEEK))
        assertEquals((1..99).toList(), replay.executed)
    }

    @Test fun progressiveTasksDoNotNeedAContinueTapAcrossHundredsOfRounds() = runBlocking {
        val replay = Replay { if (it == 251) final() else batch(it..it) }
        assertEquals("All checks passed", replay.run())
        assertEquals((1..250).toList(), replay.executed)
        assertEquals(251, replay.rounds)
    }

    @Test fun stopCanStillCancelLongWork() = runBlocking {
        val replay = Replay { if (it == 55) throw CancellationException() else batch(it..it) }
        assertTrue(runCatching { replay.run() }.exceptionOrNull() is CancellationException)
        assertEquals((1..54).toList(), replay.executed)
    }

    @Test fun repeatedUnchangedResultsAndMalformedBatchesStopWithoutAnEndlessBill() = runBlocking {
        for (invalid in listOf(false, true)) {
            val replay = Replay { round ->
                check(round <= 14)
                batch(1..1).also {
                    val call = it.getJSONArray("tool_calls").getJSONObject(0)
                    call.put("id", "id-$round")
                    if (invalid) call.getJSONObject("function").put("arguments", "{")
                }
            }
            val error = runCatching { replay.run() }.exceptionOrNull()
            assertTrue(error is EtaRunLimitException && !error.toolLoop)
            assertTrue(replay.rounds in 4..14)
            if (invalid) assertTrue(replay.executed.isEmpty())
        }
    }

    @Test fun perResponseLimitAndDuplicateProtectionRemainIndependent() = runBlocking {
        val oversized = Replay { batch(1..(ETA_MAX_CALLS + 1)) }
        assertTrue(runCatching { oversized.run() }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(oversized.executed.isEmpty())
        val duplicate = Replay { batch(1..1) }
        val error = runCatching { duplicate.run() }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("repeated"))
        assertEquals(listOf(1), duplicate.executed)
        assertEquals(2, duplicate.rounds)
    }
}
