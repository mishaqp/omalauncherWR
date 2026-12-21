package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import dev.omalauncher.eta.vendor.AgentLoop
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaReplayBoundaryTest {
    @get:Rule val folder = TemporaryFolder()
    private val profile = EtaConfig("test-credential", "test-model", EtaProviderId.OPENAI)
    private val append = "printf X >> suffix"
    private val suffix get() = File(folder.root, "suffix")
    private val arch = EtaArchTools({ true }, { script ->
        ProcessBuilder("/bin/sh", "-c", script).directory(folder.root).start()
    }, { it.destroyForcibly() }, workspace = { folder.root.absolutePath })

    private fun id() = UUID.randomUUID().toString()
    private fun request() = EtaMessage("user", "Append X once", requestId = id(), artifactTurnId = id(),
        providerOrigin = profile.provider, providerProfileKey = profile.conversationKey)

    private fun call(tool: String, args: JSONObject): JSONObject {
        val function = JSONObject().put("name", tool).put("arguments", args.toString())
        val call = JSONObject().put("id", id()).put("type", "function").put("function", function)
        return JSONObject().put("finish_reason", "tool_calls").put("tool_calls", JSONArray().put(call))
    }

    private fun command(text: String = append, cwd: String? = null) =
        call("arch_run", JSONObject().put("command", text).putOpt("cwd", cwd))

    private fun roundTrip(rows: List<EtaMessage>): List<EtaMessage> {
        val storage = mutableMapOf<String, String>()
        fun open() = EtaConversationArchive("history.bin", { key, _ -> storage[key] },
            { key, body -> storage[key] = body }, { storage.remove(it) })
        val chat = id()
        open().save(chat, null, rows, inFlight = true, profileKey = profile.conversationKey)
        return open().history(chat).messages
    }

    private suspend fun checkpoint(
        prompt: EtaMessage,
        vararg calls: JSONObject,
        prior: List<EtaMessage> = emptyList(),
        correction: String? = null,
        loseAcknowledgement: Boolean = false,
    ): List<EtaMessage> {
        val control = EtaApiControl()
        val tools = if (!loseAcknowledgement) arch else object : EtaTools by arch {
            override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult {
                val result = arch.execute(name, arguments)
                assertFalse(result.isError)
                return result.copy(isError = true, outcomeUnknown = true)
            }
        }
        val history = etaResumeHistory(prior, profile) { it }
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", prompt.text))
        var saved = emptyList<EtaMessage>()
        AgentLoop(messages, tools, profile.provider, { round, _, _ ->
            calls.getOrNull(round - 1) ?: JSONObject().put("finish_reason", "stop").put("content", "Done")
        }, { rows ->
            val last = rows.last()
            if (last.liveClarification || last.role == "tool") {
                saved = prior + prompt + rows.map { it.copy(providerOrigin = profile.provider, providerProfileKey = profile.conversationKey) }
            }
        }, { event ->
            if (correction != null && event is EtaEvent.ToolFinished) {
                assertTrue(control.steer(EtaLocalSteerRequest(correction, "Do not repeat the command")))
            }
        }, resumeHistory = history, control = control).run()
        assertTrue(saved.isNotEmpty())
        return roundTrip(saved)
    }

    private suspend fun resume(rows: List<EtaMessage>, call: JSONObject = command()): List<EtaMessage> {
        val prompt = request().copy(text = "Continue", requestId = etaLastRequestKey(rows), recoveryContinuation = true)
        return checkpoint(prompt, call, prior = rows)
    }

    private fun receipt(rows: List<EtaMessage>) = JSONObject(rows.last { it.role == "tool" }.text)

    private suspend fun clarified(size: Int, unknown: Boolean = false) {
        val prompt = request()
        val correction = id()
        val rows = checkpoint(prompt, command().put("reasoning_content", "x".repeat(size)), correction = correction,
            loseAcknowledgement = unknown)
        assertEquals("X", suffix.readText())
        assertTrue(rows.last().liveClarification)
        assertEquals(correction, rows.last().requestId)
        assertEquals(prompt.requestId, etaLastRequestKey(rows))
        val wire = AgentConversationCodec.restore(rows, profile.provider, profile.conversationKey).toString()
        assertFalse(wire.contains("_eta_done"))
        assertFalse(wire.contains("_eta_uncertain"))
        val restored = resume(rows)
        assertEquals("X", suffix.readText())
        assertEquals(if (unknown) "OUTCOME_UNKNOWN" else "ALREADY_EXECUTED", receipt(restored).getString("code"))
    }

    @Test fun clarificationReceiptIdDoesNotChangeTheActiveRequest() = runBlocking { clarified(1024) }

    @Test fun clarificationAfterAnOversizedReplyPreservesTheCompletedCommand() = runBlocking { clarified(660 * 1024) }

    @Test fun clarificationAfterAnOversizedReplyPreservesAnUnknownOutcome() = runBlocking { clarified(660 * 1024, true) }

    @Test fun aFreshRequestCanRunTheSameCommandOnceAfterAnUncertainPreviousTurn() = runBlocking {
        val first = request()
        val previous = checkpoint(first, command(), loseAcknowledgement = true)
        assertEquals("X", suffix.readText())
        val next = request()
        assertNotEquals(first.requestId, next.requestId)
        val rows = roundTrip(previous + next)
        assertEquals(next.requestId, etaLastRequestKey(rows))
        assertEquals(listOf(next), etaResumeHistory(rows, profile) { it })
        val restarted = resume(rows)
        assertEquals("XX", suffix.readText())
        assertTrue(receipt(restarted).getBoolean("ok"))
        assertEquals("ALREADY_EXECUTED", receipt(resume(restarted)).getString("code"))
        assertEquals("XX", suffix.readText())
    }

    @Test fun addingARequestIdToALegacyContinuationKeepsTheEarlierReceipt() = runBlocking {
        val first = checkpoint(request().copy(requestId = null), command())
        val continuation = request().copy(text = "Continue", recoveryContinuation = true)
        val rows = roundTrip(first + continuation)
        assertEquals(continuation.requestId, etaLastRequestKey(rows))
        assertEquals("ALREADY_EXECUTED", receipt(resume(rows)).getString("code"))
        assertEquals("X", suffix.readText())
    }

    @Test fun failedShellAlreadyChangedTheFileBeforeRestart() = runBlocking {
        val partial = "$append && false"
        val first = checkpoint(request(), command(partial))
        assertFalse(receipt(first).getBoolean("ok"))
        assertEquals(1, receipt(first).getJSONObject("result").getInt("exitCode"))
        assertEquals("X", suffix.readText())
        val second = resume(first, command(partial))
        assertEquals("X", suffix.readText())
        assertFalse(receipt(second).getBoolean("ok"))
    }

    @Test fun readingTheFileDoesNotAuthorizeRepeatingAPartiallyFailedCommand() = runBlocking {
        val partial = "$append && false"
        val read = call("arch_read_file", JSONObject().put("path", "suffix"))
        val rows = checkpoint(request(), command(partial), read, command(partial))
        val receipts = rows.filter { it.role == "tool" }.map { JSONObject(it.text) }
        assertEquals(3, receipts.size)
        assertTrue(receipts[1].getBoolean("ok"))
        assertEquals("X", receipts[1].getJSONObject("result").getString("stdout"))
        assertEquals("X", suffix.readText())
    }

    @Test fun spellingOutTheSelectedWorkingDirectoryDoesNotRepeatTheAppend() = runBlocking {
        val first = checkpoint(request(), command())
        assertEquals("X", suffix.readText())
        resume(first, command(cwd = folder.root.absolutePath))
        assertEquals("X", suffix.readText())
    }

    @Test fun currentDirectorySpellingCannotReplayAConfirmedAppendAfterRestart() = runBlocking {
        val first = checkpoint(request(), command())
        val next = resume(first, command(cwd = "./"))
        assertEquals("X", suffix.readText())
        assertEquals("ALREADY_EXECUTED", receipt(next).getString("code"))
    }

    @Test fun absoluteAndRelativePathsToOneFolderCannotRepeatAPartiallyFailedCommand() = runBlocking {
        val dir = folder.newFolder("src")
        val partial = "$append && false"
        val first = checkpoint(request(), command(partial, "./src/"))
        val next = resume(first, command(partial, dir.absolutePath))
        assertEquals("X", File(dir, "suffix").readText())
        assertEquals("PREVIOUS_ATTEMPT", receipt(next).getString("code"))
    }

    @Test fun aReceiptWithoutAConfirmedOutcomeAllowsOnlyInspectionOnResume() = runBlocking {
        val prompt = request()
        val batch = command().put("role", "assistant")
        val callId = batch.getJSONArray("tool_calls").getJSONObject(0).getString("id")
        val incomplete = AgentConversationCodec.toolResultMessage(callId, """{"result":{}}""")
        val rows = roundTrip(listOf(prompt) + listOf(batch, incomplete).map {
            AgentConversationCodec.transcriptMessage(it, profile.provider).copy(providerProfileKey = profile.conversationKey)
        })
        suffix.writeText("X")
        val read = call("arch_read_file", JSONObject().put("path", "suffix"))
        val checked = resume(rows, read)
        assertEquals("X", receipt(checked).getJSONObject("result").getString("stdout"))
        val next = resume(checked, command())
        assertEquals("X", suffix.readText())
        assertEquals("OUTCOME_UNKNOWN", receipt(next).getString("code"))
    }

    @Test fun anOlderCheckpointWithoutItsToolMessagesStillRecognizesTheOriginalCommand() = runBlocking {
        val prompt = request()
        val args = JSONObject().put("command", append).put("cwd", "./")
        val raw = JSONObject().put("role", "assistant")
            .put("_eta_done", JSONArray().put("arch_run:" + etaToolFingerprint(args)))
        val saved = EtaMessage("assistant", "", raw.toString(), profile.provider, providerProfileKey = profile.conversationKey)
        suffix.writeText("X")
        val next = resume(roundTrip(listOf(prompt, saved)), command(cwd = "./"))
        assertEquals("X", suffix.readText())
        assertEquals("ALREADY_EXECUTED", receipt(next).getString("code"))
    }

    @Test fun anUnselectedWorkspaceRecognizesGuestHomeAfterRestoringAReceipt() {
        for (name in listOf("arch_run", ANDROID_ROOT_RUN, "arch_write_file")) {
            val args = if (name == "arch_write_file") JSONObject().put("path", "suffix").put("text", "X")
                else JSONObject().put("command", append)
            val first = EtaToolLoopGuard()
            first.receipt(first.callKey(name, args, null), name, JSONObject().put("ok", true))
            val checkpoint = first.checkpoint(listOf(EtaMessage("user", "continue", liveClarification = true)))
            val restored = EtaToolLoopGuard()
            restored.restoreCheckpoint(JSONObject(checkNotNull(checkpoint.single().providerMessage)))
            args.put("cwd", EtaWorkspace.HOME)
            assertEquals("ALREADY_EXECUTED", restored.replayCode(restored.callKey(name, args, null), name))
            assertNull(restored.replayCode(restored.callKey(name, args, "/root/project"), name))
            assertNull(restored.replayCode(restored.callKey(name, args.put("cwd", "."), null), name))
        }
    }

    @Test fun replayMatchingKeepsParentTraversalAndExecutionModesDistinct() {
        val guard = EtaToolLoopGuard()
        val workspace = "/root/project"
        for (name in listOf("arch_run", ANDROID_ROOT_RUN, "arch_write_file")) {
            val args = if (name == "arch_write_file") JSONObject().put("path", "suffix").put("text", "X")
                else JSONObject().put("command", append)
            val key = guard.callKey(name, args, workspace)
            val alias = args.put("cwd", "$workspace//./")
            assertEquals(key, guard.callKey(name, alias, workspace))
            assertEquals("$workspace//./", alias.getString("cwd"))
            assertNotEquals(key, guard.callKey(name, args.put("cwd", "link/.."), workspace))
        }
        val args = JSONObject().put("command", append)
        assertNotEquals(guard.callKey("arch_run", args, workspace), guard.callKey(ANDROID_ROOT_RUN, args, workspace))
    }

    @Test fun anExplicitlyDifferentWorkingDirectoryIsADifferentCommand() = runBlocking {
        val other = folder.newFolder("other")
        val first = checkpoint(request(), command())
        resume(first, command(cwd = other.absolutePath))
        assertEquals("X", suffix.readText())
        assertEquals("X", File(other, "suffix").readText())
    }
}
