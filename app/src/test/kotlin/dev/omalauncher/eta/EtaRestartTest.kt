package dev.omalauncher.eta

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class EtaRestartTest {
    private val id = UUID.randomUUID().toString()
    private val request = UUID.randomUUID().toString()
    private val token = EtaCodexReadback(UUID.randomUUID().toString(), "turn-1")
    private val revision = UUID.randomUUID().toString()
    private val history = EtaHistorySnapshot(revision, listOf(EtaMessage("user", "Make a new face", requestId = request)),
        inFlight = true, localCodex = EtaLocalChat(token.thread))
    private val data = mutableMapOf<String, ByteArray>()
    private val vault = object : EtaPrivateFiles {
        override fun read(name: String, maxBytes: Int) = data[name]?.also { check(it.size <= maxBytes) }
        override fun write(name: String, bytes: ByteArray) { data[name] = bytes }
        override fun delete(name: String) { data.remove(name) }
        override fun names() = data.keys.toList()
        override fun <T> locked(action: () -> T) = synchronized(this, action)
    }
    private var time = 100L
    private val restart get() = EtaRestart(vault) { time }

    @Test fun provisionalReadbackIsBoundToOneAttemptEvenWhenTheUserRequestIdIsReused() {
        val attempt = UUID.randomUUID().toString()
        val message = history.messages.single().copy(artifactTurnId = attempt)
        val posted = history.copy(messages = listOf(message))
        val before = token.copy(turn = "", clientMessage = attempt)
        restart.save(id, revision, request, EtaWorkspace.HOME, before)
        assertEquals(before, restart.pending(id, posted))
        assertNull(restart.pending(id, history))
        assertNull(restart.pending(id, posted.copy(messages = listOf(message.copy(artifactTurnId = revision)))))
        val after = before.copy(turn = "server-turn")
        restart.save(id, revision, request, EtaWorkspace.HOME, after)
        assertEquals(after, restart.pending(id, posted))
    }

    @Test fun onlyTheSameInterruptedTurnCanRecoverOnce() {
        restart.save(id, revision, request, EtaWorkspace.HOME, token)
        assertEquals(token, restart.pending(id, history))
        assertNull(restart.pending(id, history.copy(revision = "changed")))
        assertNull(restart.pending(id, history.copy(workspace = "/root/other")))
        assertNull(restart.pending(id, history.copy(localCodex = EtaLocalChat(UUID.randomUUID().toString()))))
        assertNull(restart.pending(id, history.copy(localCodex = EtaLocalChat(token.thread, EtaConsoleAgent.Qwen))))
        assertNull(restart.pending(id, history.copy(inFlight = false)))
        assertNull(restart.pending(id, history.copy(messages = listOf(EtaMessage("user", "Another", requestId = id)))))
        assertNull(restart.pending(id, history.copy(messages = history.messages + EtaMessage("assistant", "Done"))))
        assertNull(restart.pending(id, history.copy(messages = history.messages + EtaMessage("user", "Wait", liveClarification = true))))
        restart.clear(id)
        assertNull(restart.pending(id, history))
    }

    @Test fun automaticContinuationKeepsItsOwnReadbackKeyBoundToTheOriginalChatAttempt() {
        val attempt = UUID.randomUUID().toString()
        val followUp = UUID.randomUUID().toString()
        val posted = history.copy(messages = listOf(history.messages.single().copy(artifactTurnId = attempt)))
        for (turn in listOf("", "t2")) {
            val key = token.copy(turn = turn, clientMessage = followUp)
            restart.save(id, revision, request, EtaWorkspace.HOME, key, attempt)
            assertEquals(key, restart.pending(id, posted))
            assertNull(restart.pending(id, history))
            assertNull(restart.pending(id, posted.copy(revision = id)))
            assertNull(restart.pending(id, history.copy(messages = listOf(history.messages.single().copy(artifactTurnId = followUp)))))
        }
    }

    @Test fun ignoresStaleOrMisplacedKeys() {
        restart.save(id, revision, request, EtaWorkspace.HOME, token)
        val other = UUID.randomUUID().toString()
        data["$other.json"] = data.values.single()
        assertNull(restart.pending(other, history))
        time += 25 * 60 * 60 * 1000L
        assertNull(restart.pending(id, history))
    }

    @Test fun readbackMustNotCompleteTheTaskWithMissingOrChangedOutputs() {
        fun checks(state: EtaRecoveryFileState) = EtaRecoveryCheck(
            EtaRecoveryStep("id", "fileChange", EtaToolStatus.Done), listOf(EtaRecoveryFileCheck(EtaRecoveryFile("/root/a"), state)))
        assertTrue(etaRestartOutputsMatch(emptyList()))
        assertFalse(etaRestartOutputsMatch(listOf(checks(EtaRecoveryFileState.Missing))))
        assertFalse(etaRestartOutputsMatch(listOf(checks(EtaRecoveryFileState.Matches), checks(EtaRecoveryFileState.Different))))
        assertTrue(etaRestartOutputsMatch(listOf(checks(EtaRecoveryFileState.Different), checks(EtaRecoveryFileState.Matches))))
        assertFalse(etaRestartOutputsMatch(listOf(checks(EtaRecoveryFileState.Unverified))))
        assertFalse(etaRestartOutputsMatch(listOf(checks(EtaRecoveryFileState.Present))))
        assertFalse(etaRestartOutputsMatch(listOf(checks(EtaRecoveryFileState.Matches).copy(files = emptyList()))))
        assertFalse(etaRestartOutputsMatch(listOf(EtaRecoveryCheck(
            EtaRecoveryStep("id", "fileChange", EtaToolStatus.Running), emptyList()))))
    }
}
