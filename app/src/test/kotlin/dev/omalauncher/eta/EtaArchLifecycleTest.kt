package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentLoop
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaArchLifecycleTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun pauseDoesNotRedispatchOrLoseTheRunningProcessAcrossObservers() = runBlocking {
        val started = CompletableDeferred<EtaArchCheck>()
        val finished = CompletableDeferred<String>()
        val control = EtaApiControl()
        val receipts = mutableListOf<String>()
        val command = "printf X >> executions; until test -f resume; do sleep 0.1; done; printf done"
        val tools = EtaArchTools({ true }, { script -> ProcessBuilder("/bin/sh", "-c", script).directory(folder.root).start() },
            { it.destroyForcibly() })
        val function = JSONObject().put("name", "arch_run").put("arguments", JSONObject().put("command", command).toString())
        val call = JSONObject().put("id", "from-provider").put("type", "function").put("function", function)
        val rows = JSONArray().put(JSONObject().put("role", "user").put("content", "Check"))
        var requests = 0
        val run = async {
            AgentLoop(rows, tools, EtaProviderId.OPENAI, { round, input, _ ->
                requests++
                if (round == 1) JSONObject().put("finish_reason", "tool_calls").put("tool_calls", JSONArray().put(call))
                else {
                    val results = (0 until input.length()).map(input::getJSONObject).filter { it.optString("role") == "tool" }
                    assertEquals(1, results.size)
                    assertEquals("from-provider", results.single().getString("tool_call_id"))
                    JSONObject().put("finish_reason", "stop").put("content", "ok")
                }
            }, {}, { event ->
                when (event) {
                    is EtaEvent.ToolStarted -> {
                        val check = checkNotNull(event.archCheck)
                        check.redact = { it }
                        assertTrue(started.complete(check))
                    }
                    is EtaEvent.ToolFinished -> {
                        receipts += checkNotNull(event.archCheckId)
                        assertTrue(finished.complete(checkNotNull(started.await().takeSummary())))
                    }
                    else -> Unit
                }
            }, control = control).run()
        }
        try {
            withTimeout(15_000) {
                val check = started.await()
                check.progress.first { it != null }
                assertTrue(control.pause())
                assertEquals(EtaControlPhase.Pausing, control.phase)
                File(folder.root, "resume").createNewFile()
                assertTrue("done" in finished.await())
                assertEquals(EtaControlPhase.Paused, control.phase)
                assertEquals(1, requests)
                assertTrue(control.resume())
                assertEquals("ok", run.await())
                assertEquals(2, requests)
                assertEquals(listOf(check.id), receipts)
                assertEquals("X", File(folder.root, "executions").readText())
            }
        } finally {
            File(folder.root, "resume").createNewFile()
            run.cancel()
        }
    }

    @Test fun onlyLocalArchIdsSurviveJournalRoundTrip() {
        val id = EtaArchCheck("sensitive provider id", null).id
        val cards = listOf(
            EtaToolCard("arch_run", EtaToolStatus.Done, "ok", toolId = id),
            EtaToolCard("arch_run", EtaToolStatus.Stopped, toolId = "raw provider id"),
            EtaToolCard(ANDROID_ROOT_RUN, EtaToolStatus.Done, toolId = id),
        )
        val encoded = encodeEtaRunJournal(cards)
        assertFalse("provider id" in encoded.toString())
        assertEquals(listOf(id, null, null), decodeEtaRunJournal(encoded).map { it.toolId })
    }
}
