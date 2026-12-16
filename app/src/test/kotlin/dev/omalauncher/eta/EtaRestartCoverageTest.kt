package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaRestartCoverageTest {
    private val files = mutableMapOf<String, ByteArray>()
    private fun reopen() = EtaRecoveryJournal(object : EtaPrivateFiles {
        override fun read(name: String, maxBytes: Int) = files[name]?.also { check(it.size <= maxBytes) }
        override fun write(name: String, bytes: ByteArray) { files[name] = bytes }
        override fun delete(name: String) { files.remove(name) }
        override fun names() = files.keys.toList()
        override fun <T> locked(action: () -> T) = synchronized(this, action)
    })

    private fun afterRestart(steps: List<EtaRecoveryStep>): List<EtaRecoveryCheck> {
        reopen().save("same-chat", steps)
        return reopen().load("same-chat").map { step ->
            EtaRecoveryCheck(step, step.files.map { EtaRecoveryFileCheck(it, EtaRecoveryFileState.Matches) })
        }
    }

    private val known = EtaRecoveryStep("req:1", "fileChange", EtaToolStatus.Done,
        listOf(EtaRecoveryFile("/root/a", "a".repeat(64))))

    @Test fun truncatedPathsCannotVerifyAnEntireChange() {
        val files = (1..ETA_RECOVERY_FILE_LIMIT + 1).map { EtaRecoveryFile("/root/file$it", "a".repeat(64)) }
        assertFalse(etaRestartOutputsMatch(afterRestart(listOf(known.copy(files = files)))))
        assertTrue(etaRestartOutputsMatch(afterRestart(listOf(known.copy(files = files.dropLast(1))))))
    }

    @Test fun theRetainedTailDoesNotCertifyAnEvictedWrite() {
        var steps = listOf(known)
        repeat(ETA_RECOVERY_STEP_LIMIT + 1) { n ->
            steps = boundEtaRecoverySteps(steps + EtaRecoveryStep("req:read$n", "webSearch", EtaToolStatus.Done))
        }
        assertFalse(etaRestartOutputsMatch(afterRestart(steps)))
        assertTrue(etaRestartOutputsMatch(afterRestart(listOf(known))))
    }

    @Test fun onlyAnUnresolvedEvictionBlocksManualContinuationOfALongTask() {
        for (status in listOf(EtaToolStatus.Done, EtaToolStatus.Running)) {
            var steps = listOf(known.copy(status = status))
            repeat(ETA_RECOVERY_STEP_LIMIT * 2) { n ->
                steps = boundEtaRecoverySteps(steps + EtaRecoveryStep("req:read$n", "webSearch", EtaToolStatus.Done))
            }
            val saved = afterRestart(steps)
            assertFalse(etaRestartOutputsMatch(saved))
            assertEquals(status == EtaToolStatus.Running, saved.any { it.step.blocksLocalReplay() })
        }
    }

    @Test fun anUnfinishedCommandCannotBeCertifiedByTheAnswer() {
        for (status in listOf(EtaToolStatus.Running, EtaToolStatus.Stopped, EtaToolStatus.PackageMayContinue)) {
            val command = EtaRecoveryStep("req:cmd", "commandExecution", status)
            assertFalse(etaRestartOutputsMatch(afterRestart(listOf(command))))
        }
    }

    @Test fun anEmptyJournalCanOnlyConfirmAnAnswerWithNoRecoveredEffects() {
        val key = EtaCodexReadback("thread", "turn")
        val chat = JSONObject().put("type", "agentMessage").put("phase", "final_answer").put("text", "finished")
        val items = JSONArray().put(chat)
        val reply = JSONObject().put("data", JSONArray().put(JSONObject().put("id", "turn").put("status", "completed")
            .put("itemsView", "full").put("items", items)))
        assertTrue(etaRestartOutputsMatch(emptyList(), key.finalAnswer(reply)!!.readbackEffects))
        items.put(0, JSONObject().put("type", "fileChange").put("id", "write-1")).put(chat)
        val result = key.finalAnswer(reply)!!
        assertFalse(etaRestartOutputsMatch(emptyList(), result.readbackEffects))
        assertFalse(etaRestartOutputsMatch(afterRestart(listOf(known)), result.readbackEffects))
        val matching = known.copy(id = "req:attempt:" + etaRecoveryItemKey("write-1"))
        assertTrue(etaRestartOutputsMatch(afterRestart(listOf(matching)), result.readbackEffects))
        assertFalse(etaRestartOutputsMatch(afterRestart(listOf(matching.copy(incomplete = true))), result.readbackEffects))
    }

    @Test fun aModelChangePreservesReceiptsOnlyForTheOriginalRecipientAndRequest() {
        val config = EtaConfig("secret", "a", EtaProviderId.OPENAI)
        val current = EtaMessage("user", "current")
        val effect = EtaMessage("tool", "done", "raw secret", config.provider, providerProfileKey = config.conversationKey)
        val more = EtaMessage("user", "continue", recoveryContinuation = true)
        val rows = listOf(EtaMessage("user", "old"), effect, current, effect, more, EtaMessage("activity", "card"))
        assertEquals(listOf(current, effect.copy(providerMessage = "raw [redacted]"), more),
            etaResumeHistory(rows, config.copy(model = "b")) { config.redact(it) })
        assertTrue(etaResumeHistory(rows, config.copy(apiKey = "other")) { it }.isEmpty())
        assertTrue(etaResumeHistory(rows + EtaMessage("user", "new"), config) { it }.none { it.role == "tool" })
    }
}
