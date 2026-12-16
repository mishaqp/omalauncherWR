package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.EtaApiTranscript
import dev.omalauncher.eta.vendor.etaProviderWindow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaProviderWindowTest {
    private fun row(role: String, content: Any) = JSONObject().put("role", role).put("content", content)

    private fun JSONArray.batch(id: Int, vararg results: String) {
        val calls = JSONArray()
        for (index in results.indices) {
            val function = JSONObject().put("name", "read").put("arguments", "{}")
            calls.put(JSONObject().put("id", "$id-$index").put("type", "function").put("function", function))
        }
        put(row("assistant", JSONObject.NULL).put("tool_calls", calls))
        results.forEachIndexed { index, text -> put(AgentConversationCodec.toolResultMessage("$id-$index", text)) }
    }

    @Test fun continuingTwiceDoesNotSplitThePreviousToolBatchAtTheMessageLimit() {
        for (size in listOf(47, 50, ETA_MAX_CALLS)) {
            val rows = JSONArray().apply { batch(0, *Array(size) { "saved-$it" }) }
            val provider = EtaProviderId.OPENAI
            val batch = (0 until rows.length()).map { AgentConversationCodec.transcriptMessage(rows.getJSONObject(it), provider) }
            val turn = listOf(EtaMessage("user", "original")) + batch + EtaMessage("user", "detail", liveClarification = true) +
                EtaMessage("user", "continue", recoveryContinuation = true)
            val restored = AgentConversationCodec.restore(retainEtaTranscript(turn), provider)
            assertEquals(size, restored.count { it.optString("role") == "tool" })
            assertEquals("saved-0", restored.first { it.optString("role") == "tool" }.getString("content"))
            assertEquals("continue", restored.last().getString("content"))
        }
    }

    @Test fun smallHistoryWithLargeCurrentAttachmentReusesTheArray() {
        val image = JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "x".repeat(300_000)))
        val rows = JSONArray().put(row("user", "earlier")).put(row("assistant", "ok"))
            .put(row("user", JSONArray().put(image))).apply { batch(0, "result") }
        assertSame(rows, etaProviderWindow(rows))
    }

    @Test fun longTaskRetainsAttachmentsInstructionsAndCompleteRecentBatches() {
        val image = JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,AAAA"))
        val prompt = row("user", JSONArray().put(JSONObject().put("type", "text").put("text", "create page")).put(image))
        val rows = JSONArray().put(row("system", "start")).put(row("developer", "tools")).put(prompt)
        val text = "данные".repeat(300)
        repeat(150) { index -> rows.batch(index, text, "result $index") }
        rows.put(row("system", "follow through"))
        val length = rows.length()
        val window = etaProviderWindow(rows)
        assertEquals(length, rows.length())
        for (index in 0..2) assertSame(rows.get(index), window.get(index))
        assertEquals("assistant", window.getJSONObject(3).getString("role"))
        assertEquals(0, (window.length() - 4) % 3)
        val kept = (window.length() - 4) / 3
        assertTrue(kept in 1 until 150)
        for (offset in 1..(kept * 3 + 1)) assertSame(rows.get(rows.length() - offset), window.get(window.length() - offset))
        assertTrue(window.toString().encodeToByteArray().size < 225 * 1024)
    }

    @Test fun byteBudgetCompressesTheWholeOlderBatchAndLeavesTheRecentResultIntact() {
        val text = "Я".repeat(48 * 1024)
        val rows = JSONArray().put(row("user", "go")).apply {
            batch(1, text, text)
            batch(2, "x".repeat(56 * 1024))
        }
        val window = etaProviderWindow(rows)
        assertEquals(6, window.length())
        assertSame(rows.get(1), window.get(1))
        assertSame(rows.get(4), window.get(4))
        assertSame(rows.get(5), window.get(5))
        for (i in 2..3) {
            val receipt = JSONObject(window.getJSONObject(i).getString("content"))
            assertTrue(receipt.getBoolean("truncated"))
            assertTrue(receipt.getString("result").startsWith("Я"))
        }
        assertTrue(window.toString().encodeToByteArray().size < 225 * 1024)
    }

    @Test fun oversizedLastBatchKeepsTheRequestAndEveryCompletedCall() {
        val text = "x".repeat(60 * 1024)
        val rows = JSONArray().put(row("user", "check")).apply {
            batch(1, "older")
            batch(2, text, text, text, text)
        }
        val window = etaProviderWindow(rows)
        assertEquals(8, window.length())
        assertSame(rows.get(0), window.get(0))
        assertSame(rows.get(3), window.get(3))
        for (i in 4..7) {
            val message = window.getJSONObject(i)
            val receipt = JSONObject(message.getString("content"))
            assertEquals(message.getString("tool_call_id"), receipt.getString("details"))
            assertTrue(receipt.getString("result").startsWith("x"))
        }
        assertTrue(window.toString().encodeToByteArray().size < 225 * 1024)
    }

    @Test fun repeatedCompactionKeepsTheRequestWithoutInjectingInstructions() {
        var rows = JSONArray().put(row("user", "adjust my grid"))
        repeat(30) {
            rows.batch(it, "x".repeat(48 * 1024))
            rows = etaProviderWindow(rows)
        }
        assertEquals("adjust my grid", rows.getJSONObject(0).getString("content"))
        assertEquals(0, (0 until rows.length()).count { rows.getJSONObject(it).getString("role") == "system" })
        assertEquals("29-0", rows.getJSONObject(rows.length() - 1).getString("tool_call_id"))
    }

    @Test fun checkpointKeepsVisibleTextCompleteRecentResultsAndInterruptedReceipts() {
        val history = EtaApiTranscript()
        val provider = EtaProviderId.DEEPSEEK
        val large = JSONObject().put("ok", true).put("result", "я".repeat(27 * 1024)).toString()
        repeat(5) { id ->
            val rows = JSONArray().apply { batch(id, large, large) }
            if (id == 0) rows.getJSONObject(0).put("content", "starting")
            for (i in 0 until if (id == 4) 2 else 3) {
                history.add(AgentConversationCodec.transcriptMessage(rows.getJSONObject(i), provider))
            }
        }
        val snapshot = history.snapshot()
        assertEquals("starting", snapshot.first().text)
        assertEquals(null, snapshot.first().providerMessage)
        assertTrue(snapshot.none { it.providerMessage?.contains("0-0") == true })
        val restored = AgentConversationCodec.restore(listOf(EtaMessage("user", "design")) + snapshot, provider)
        assertEquals("design", restored.first().getString("content"))
        assertEquals("4-0", restored[restored.lastIndex - 1].getString("tool_call_id"))
        assertEquals("4-1", restored.last().getString("tool_call_id"))
        assertTrue(restored.last().getString("content").contains("TOOL_INTERRUPTED"))
    }

    @Test fun aLongResumedTaskPreservesTheOriginalRequestAndItsClarification() {
        val saved = listOf(EtaMessage("user", "old"), EtaMessage("user", "fix the dock"),
            EtaMessage("user", "only on page 2", liveClarification = true),
            EtaMessage("user", "continue", recoveryContinuation = true))
        val rows = JSONArray().put(row("system", etaApiCheckpoint(saved) { it }.toString())).put(row("user", "continue"))
        repeat(30) { rows.batch(it, "x".repeat(12 * 1024)) }
        val result = etaProviderWindow(rows)
        val context = result.getJSONObject(0).getString("content")
        assertTrue("fix the dock" in context && "only on page 2" in context && "old" !in context)
        assertEquals("continue", result.getJSONObject(1).getString("content"))
    }

    @Test fun oldTurnsCannotLoseTheirQuestionAndLeaveAnAnswerInTheWindow() {
        val rows = JSONArray().put(row("system", "setup")).put(row("user", "first"))
            .apply { repeat(5) { batch(it, "x".repeat(48 * 1024)) } }
            .put(row("assistant", "completed")).put(row("user", "next"))
        val window = etaProviderWindow(rows)
        assertEquals(2, window.length())
        assertSame(rows.get(0), window.get(0))
        assertSame(rows.get(rows.length() - 1), window.get(1))
    }
}
