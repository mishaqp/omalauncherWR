package dev.omalauncher.eta

import java.io.IOException
import dev.omalauncher.eta.vendor.AgentConversationCodec
import org.json.JSONArray
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaConversationArchiveTest {
    private val id = "11111111-2222-4333-8444-555555555555"
    private val firstTurn = listOf(EtaMessage("user", "First question"), EtaMessage("assistant", "First answer"))

    private class Files {
        val contents = mutableMapOf<String, String>()
        val writes = mutableListOf<String>()
        var failNextIndexWrite = false

        fun open() = EtaConversationArchive(
            "history.bin",
            { name, limit -> contents[name]?.also { require(it.encodeToByteArray().size <= limit) } },
            { name, text ->
                if (name == "index-history.bin" && failNextIndexWrite) {
                    failNextIndexWrite = false
                    throw IOException("Simulated index write failure")
                }
                contents[name] = text
                writes += name
            },
            { name -> contents.remove(name) },
        )
    }

    @Test fun aPlanEditSurvivesRestoreAndCannotBeInferredFromMessageText() {
        val files = Files()
        val body = listOf(EtaMessage("user", "Plan updated"),
            EtaMessage("user", "Plan updated", liveClarification = true, planRevision = true),
            EtaMessage("user", "Plan updated", liveClarification = true),
            EtaMessage("assistant", "Plan updated", planRevision = true))
        files.open().save(id, null, body, inFlight = true)
        val history = etaDisplayHistory(files.open().history(id).messages)
        assertEquals(listOf(false, true, false, false), history.map { it.planRevision })
        assertEquals(body.map { it.text }, history.map { it.text })
    }

    @Test fun retryPermissionSurvivesAProcessDeathButIsBoundToOneUnchangedRequest() {
        val files = Files()
        val store = files.open()
        val profile = EtaConfig("key", "model", EtaProviderId.OPENAI).conversationKey
        val row = EtaMessage("user", "Task", requestId = id, providerProfileKey = profile, providerOrigin = EtaProviderId.OPENAI)
        val revision = store.save(id, null, listOf(row), inFlight = true, profileKey = profile).revision
        val token = EtaDeferredRetry(id, id, 1_000, 5_000)
        store.setRetry(id, revision, token)
        val restarted = files.open()
        val previous = restarted.history(id)
        assertEquals(token, previous.retry)
        assertTrue(previous.allowsRetry(token, id, profile, 5_000))
        assertEquals(row, previous.retryRequest(token, id, profile, 5_000))
        assertNull(previous.retryRequest(token, id, profile, 4_999))
        assertFalse(previous.allowsRetry(token, id, profile, 4_999))
        assertFalse(previous.allowsRetry(token, null, profile, 5_000))
        assertFalse(previous.allowsRetry(token, id.reversed(), profile, 5_000))
        assertFalse(previous.allowsRetry(token, id, null, 5_000))
        assertFalse(previous.allowsRetry(token, id, "other", 5_000))
        assertFalse(previous.allowsRetry(token, id, profile, 86_401_001))
        assertFalse(previous.copy(localCodex = EtaLocalChat()).allowsRetry(token, id, profile, 5_000))
        assertFalse(previous.copy(lastStep = EtaSavedStep("arch_run", true)).allowsRetry(token, id, profile, 5_000))
        for (changed in listOf(row.copy(text = ""), row.copy(liveClarification = true),
            row.copy(recoveryContinuation = true), row.copy(role = "assistant"), row.copy(requestId = null),
            row.copy(attachmentNames = listOf("file.txt")), row.copy(imageAttachmentNames = listOf("pic.png")))) {
            assertFalse(previous.copy(messages = listOf(changed)).allowsRetry(token, id, profile, 5_000))
        }
        assertThrows(EtaHistoryConflict::class.java) { restarted.takeRetry(id, revision, token.copy(retryAt = 6_000)) }
        assertEquals(token, restarted.history(id).retry)
        files.failNextIndexWrite = true
        assertThrows(IOException::class.java) { restarted.takeRetry(id, revision, token) }
        assertEquals(token, restarted.history(id).retry)
        restarted.takeRetry(id, revision, token)
        assertNull(files.open().history(id).retry)
        assertThrows(EtaHistoryConflict::class.java) { store.takeRetry(id, revision, token) }
        store.setRetry(id, revision, token)
        val next = store.save(id, revision, listOf(row, EtaMessage("assistant", "done")), inFlight = true)
        assertNull(files.open().history(id).retry)
        assertThrows(EtaHistoryConflict::class.java) { store.setRetry(id, revision, token) }
        assertTrue(store.finishRun(id, next.revision))
        assertThrows(EtaHistoryConflict::class.java) { store.setRetry(id, next.revision, token) }
    }

    @Test fun changingProjectRevokesTheSavedRetryEvenIfSwitchedBack() {
        val files = Files()
        val archive = files.open()
        val profile = EtaConfig("key", "model", EtaProviderId.OPENAI).conversationKey
        val version = archive.save(id, null, listOf(EtaMessage("user", "do it", requestId = id)),
            inFlight = true, profileKey = profile).revision
        val token = EtaDeferredRetry(id, id, 1_000, 4_000)
        archive.setRetry(id, version, token)
        archive.setWorkspace(id, version, "/root/work")
        archive.setWorkspace(id, version, null)
        assertNull(files.open().history(id).retry)
        assertThrows(EtaHistoryConflict::class.java) { files.open().takeRetry(id, version, token) }
    }

    @Test fun retryMetadataRejectsInvalidOrUnboundedDelays() {
        val token = EtaDeferredRetry(id, id, 1_000, 3_000)
        assertEquals(token, EtaDeferredRetry.read(token.json()))
        for (broken in listOf(token.copy(started = -1), token.copy(retryAt = 999), token.copy(retryAt = Long.MAX_VALUE),
            token.copy(epoch = "wrong"), token.copy(request = "legacy"))) {
            assertNull(EtaDeferredRetry.read(broken.json()))
        }
        assertNull(EtaDeferredRetry.read(null))
    }

    @Test fun aPinnedChatSurvivesNewMessagesAndKeepsItsLatestPreview() {
        val archive = Files().open()
        val first = archive.save(id, null, firstTurn)
        assertFalse(archive.conversations().single().pinned)
        assertTrue(archive.setPinned(id, true).single().pinned)
        val latest = archive.save(id, first.revision, firstTurn + EtaMessage("assistant", "Latest reply"))
        assertTrue(latest.conversations.single().pinned)
        assertEquals("Latest reply", latest.conversations.single().preview)
        assertFalse(archive.setPinned(id, false).single().pinned)
        archive.save(id, latest.revision, emptyList())
        assertTrue(archive.setPinned(id, true).isEmpty())
    }

    @Test fun archivedPlanRemainsUnderItsRequestAndOldRowsDoNotAcquireOne() {
        val files = Files()
        val archive = files.open()
        val legacy = archive.save(id, null, firstTurn)
        assertEquals(firstTurn, files.open().history(id).messages)
        val plan = EtaTurnPlan(listOf(EtaPlanStep("Edit", EtaPlanStatus.Active), EtaPlanStep("Test", EtaPlanStatus.Pending)), EtaRunOutcome.Stopped)
        val rows = firstTurn + EtaMessage("user", "Change the files", turnPlan = plan)
        archive.save(id, legacy.revision, rows, inFlight = true)
        val restored = files.open().history(id)
        assertEquals(rows, restored.messages)
        assertEquals(listOf(null, null, plan), etaDisplayHistory(restored.messages).map(EtaMessage::turnPlan))
    }

    @Test
    fun profileBindingSurvivesReopeningAndDefaultSavesWithoutChangingOtherChats() {
        val files = Files()
        val archive = files.open()
        val otherId = "06060606-2222-4333-8444-555555555555"
        val first = archive.save(id, null, firstTurn, profileKey = "OPENAI:gpt-5.3")
        archive.save(otherId, null, firstTurn)

        assertEquals("OPENAI:gpt-5.3", files.open().history(id).profileKey)
        assertNull(files.open().history(otherId).profileKey)
        val updated = files.open().save(id, first.revision, firstTurn + EtaMessage("user", "Please elaborate"), inFlight = true)
        assertTrue(archive.finishRun(id, updated.revision))
        assertEquals("OPENAI:gpt-5.3", files.open().history(id).profileKey)
        archive.save(id, updated.revision, firstTurn, profileKey = "DEEPSEEK:deepseek-chat")
        assertEquals("DEEPSEEK:deepseek-chat", files.open().history(id).profileKey)
        assertNull(files.open().history(otherId).profileKey)
    }

    @Test fun localOptionsStayWithOneChatAndDoNotChangeItsThreadOrAccess() {
        val files = Files()
        val archive = files.open()
        val id2 = "06060606-2222-4333-8444-555555555555"
        val local = EtaLocalChat("05050505-2222-4333-8444-555555555555", EtaConsoleAgent.Qwen,
            restoreCliPermissions = true, fullArchAccess = true)
        val first = archive.save(id, null, firstTurn, localCodex = local)
        archive.save(id2, null, firstTurn, localCodex = EtaLocalChat())
        val selected = EtaConsoleSettings("qwen4-max", "high")
        assertThrows(EtaHistoryConflict::class.java) { archive.setLocalOptions(id, "stale", selected) }
        val updated = archive.setLocalOptions(id, first.revision, selected)
        assertEquals(local.copy(settings = selected), updated)
        assertEquals(updated, files.open().history(id).localCodex)
        assertEquals(EtaConsoleSettings(), files.open().history(id2).localCodex?.settings)
        assertEquals(firstTurn, files.open().history(id).messages)
        val changedAccess = archive.setLocalAccess(id, first.revision, false)
        assertEquals(selected, changedAccess.settings)
        assertEquals(EtaConsoleSettings(), archive.setLocalOptions(id, first.revision, EtaConsoleSettings()).settings)
    }

    @Test
    fun opensOldIndexAndBothOriginalHistoryFilenames() {
        val files = Files()
        files.contents["index-history.bin"] = """
            [
              {"id":"legacy","title":"Oldest chat","preview":"Oldest reply"},
              {"id":"$id","title":"Another chat","preview":"Another reply"}
            ]
        """.trimIndent()
        files.contents["history.bin"] = """
            [{"role":"user","text":"Oldest chat"},{"role":"assistant","text":"Oldest reply"}]
        """.trimIndent()
        files.contents["$id-history.bin"] = """
            [{"role":"user","text":"Another chat"},{"role":"assistant","text":"Another reply","message":"original wire data","provider":"DEEPSEEK"}]
        """.trimIndent()
        val archive = files.open()
        val oldest = listOf(EtaMessage("user", "Oldest chat"), EtaMessage("assistant", "Oldest reply"))
        val another = listOf(
            EtaMessage("user", "Another chat"),
            EtaMessage("assistant", "Another reply", "original wire data", EtaProviderId.DEEPSEEK),
        )

        assertNull(archive.history("legacy").profileKey)
        assertNull(archive.history(id).profileKey)

        assertEquals(
            listOf(
                EtaConversationSummary("legacy", "Oldest chat", "Oldest reply"),
                EtaConversationSummary(id, "Another chat", "Another reply"),
            ),
            archive.conversations(),
        )
        assertEquals(oldest, archive.history("legacy").messages)
        val original = archive.history(id)
        assertFalse(original.inFlight)
        assertNull(original.localCodex)
        assertNull(original.lastStep)
        assertEquals(another, original.messages)
        val updated = another + EtaMessage("user", "Follow-up")
        val committed = archive.save(id, original.revision, updated)

        val reopened = files.open()
        assertEquals(updated, reopened.history(id).messages)
        assertEquals(committed.revision, reopened.history(id).revision)
        assertEquals(oldest, reopened.history("legacy").messages)
    }

    @Test
    fun savingAnotherConversationPreservesAnExistingRunMarker() {
        val files = Files()
        files.contents["index-history.bin"] = """
            [{"id":"$id","title":"Question","preview":"Working","in_flight":true}]
        """.trimIndent()
        val secondId = "22222222-2222-4333-8444-555555555555"
        files.open().save(secondId, null, firstTurn)

        val entries = JSONArray(files.contents.getValue("index-history.bin"))
        val original = (0 until entries.length()).map(entries::getJSONObject).single { it.getString("id") == id }
        assertTrue(original.optBoolean("in_flight"))
    }

    @Test
    fun unrelatedIndexEditPreservesLocalThreadAndResumableStep() {
        val files = Files()
        val secondId = "22222222-2222-4333-8444-555555555555"
        val thread = "019ada38-f2ac-77ad-9a34-3fd8226121f3"
        files.contents["index-history.bin"] = """
            [{"id":"$id","title":"Question","preview":"Working","in_flight":true,
              "local_codex":{"thread_id":"$thread"},"last_step":{"label":"Compile widget","completed":false}}]
        """.trimIndent()
        files.open().save(secondId, null, firstTurn)

        files.contents["$id-history.bin"] = """[{"role":"user","text":"Question"}]"""
        assertEquals(EtaLocalChat(thread, restoreCliPermissions = true), files.open().history(id).localCodex)
        val entries = JSONArray(files.contents.getValue("index-history.bin"))
        val row = (0 until entries.length()).map(entries::getJSONObject).single { it.getString("id") == id }
        assertEquals(thread, row.optJSONObject("local_codex")?.optString("thread_id"))
        assertEquals("Compile widget", row.optJSONObject("last_step")?.optString("label"))
    }

    @Test
    fun localModeExistsBeforeTheThreadIdAndOrdinaryCheckpointsKeepTheBinding() {
        val files = Files()
        val archive = files.open()
        val thread = "019ada38-f2ac-77ad-9a34-3fd8226121f3"
        val initial = archive.save(id, null, firstTurn, inFlight = true, localCodex = EtaLocalChat())
        assertEquals(EtaLocalChat(), files.open().history(id).localCodex)

        val bound = archive.save(id, initial.revision, firstTurn, inFlight = true, localCodex = EtaLocalChat(thread))
        val next = archive.save(id, bound.revision, firstTurn, inFlight = true)
        val again = archive.save(id, next.revision, firstTurn, inFlight = true, localCodex = EtaLocalChat())
        assertEquals(EtaLocalChat(thread), files.open().history(id).localCodex)
        assertThrows(IllegalArgumentException::class.java) {
            archive.save(id, again.revision, firstTurn, localCodex = EtaLocalChat("00000000-0000-0000-0000-000000000001"))
        }
        assertEquals(again.revision, files.open().history(id).revision)
        assertThrows(IllegalArgumentException::class.java) { EtaLocalChat("invalid") }
    }

    @Test
    fun fullArchAccessIsOnlyForTheSelectedChatAndRemembersWhenCliPermissionsMustBeRestored() {
        val files = Files()
        val archive = files.open()
        val other = "22222222-2222-4333-8444-555555555555"
        val thread = "019ada38-f2ac-77ad-9a34-3fd8226121f3"
        val first = archive.save(id, null, firstTurn, inFlight = true, localCodex = EtaLocalChat(thread))
        archive.save(other, null, firstTurn, localCodex = EtaLocalChat())
        val full = archive.setLocalAccess(id, first.revision, true)
        assertEquals(EtaLocalChat(thread, restoreCliPermissions = true, fullArchAccess = true), full)
        assertEquals(EtaLocalChat(), files.open().history(other).localCodex)
        assertEquals(full, files.open().history(id).localCodex)
        assertThrows(EtaHistoryConflict::class.java) { archive.setLocalAccess(id, "stale", false) }
        val inherited = archive.setLocalAccess(id, first.revision, false)
        assertEquals(EtaLocalChat(thread, restoreCliPermissions = true), inherited)
        assertEquals(inherited, files.open().history(id).localCodex)
        assertEquals(firstTurn, files.open().history(id).messages)
    }

    @Test
    fun unknownAgentOrInvalidStoredIdNeverSelectsAnotherConsoleSession() {
        val files = Files()
        files.contents["$id-history.bin"] = """[{"role":"user","text":"Question"}]"""
        val secondId = "22222222-2222-4333-8444-555555555555"
        for (binding in listOf("""{"agent":"opencode","thread_id":"ses_1234567890abcdefghij"}""",
            """{"agent":"future"}""", """{"thread_id":"caps-or-arguments"}""")) {
            files.contents["index-history.bin"] = """[{"id":"$id","title":"Question","preview":"Working","local_codex":$binding}]"""
            val archive = files.open()
            assertThrows(IOException::class.java) { archive.history(id) }
            archive.save(secondId, null, firstTurn)
            assertEquals(firstTurn, files.open().history(secondId).messages)
        }
    }

    @Test
    fun bindingAConsoleSessionWritesOnlyTheIndexAndKeepsTheRunRevision() {
        for (agent in listOf(EtaConsoleAgent.Codex, EtaConsoleAgent.Qwen)) {
            val files = Files()
            val archive = files.open()
            val local = EtaLocalChat(agent = agent, fullArchAccess = true, restoreCliPermissions = true)
            val start = archive.save(id, null, firstTurn, inFlight = true, localCodex = local)
            val thread = "05050505-2222-4333-8444-555555555555"
            files.writes.clear()
            archive.bindLocalThread(id, start.revision, agent, thread)
            archive.bindLocalThread(id, start.revision, agent, thread)
            assertEquals(listOf("index-history.bin"), files.writes)
            val reopened = files.open().history(id)
            assertEquals(start.revision, reopened.revision)
            assertEquals(firstTurn, reopened.messages)
            assertEquals(local.copy(threadId = thread), reopened.localCodex)
            assertThrows(EtaHistoryConflict::class.java) {
                archive.bindLocalThread(id, start.revision, agent, "00000000-0000-0000-0000-000000000001")
            }
            assertTrue(archive.finishRun(id, start.revision))
            assertThrows(EtaHistoryConflict::class.java) { archive.bindLocalThread(id, start.revision, agent, thread) }
        }
    }

    @Test fun streamRecoveryRechecksAccessAndWorkspaceEvenWhenTheHistoryRevisionHasNotChanged() {
        val archive = Files().open()
        val local = EtaLocalChat("05050505-2222-4333-8444-555555555555")
        val version = requireNotNull(archive.save(id, null, firstTurn, inFlight = true,
            initialWorkspace = "/root/app", localCodex = local).revision)
        fun checkCurrent() = archive.checkCodexRun(id, version, local, "/root/app")
        checkCurrent()
        archive.setWorkspace(id, version, "/root/other")
        assertThrows(EtaHistoryConflict::class.java) { checkCurrent() }
        archive.setWorkspace(id, version, "/root/app")
        archive.setLocalAccess(id, version, enabled = true)
        assertThrows(EtaHistoryConflict::class.java) { checkCurrent() }
        val changed = requireNotNull(archive.history(id).localCodex)
        archive.checkCodexRun(id, version, changed, "/root/app")
        archive.finishRun(id, version)
        assertThrows(EtaHistoryConflict::class.java) { archive.checkCodexRun(id, version, changed, "/root/app") }
    }

    @Test fun recoveryOnlyReplacesTheExpectedCodexThreadOfTheCurrentRun() {
        val files = Files()
        val archive = files.open()
        val local = EtaLocalChat("05050505-2222-4333-8444-555555555555", restoreCliPermissions = true)
        val newThread = "aaaaaaaa-2222-4333-8444-555555555555"
        val revision = archive.save(id, null, firstTurn, inFlight = true, initialWorkspace = "/root/app", localCodex = local).revision
        fun replace(chat: EtaLocalChat = local, folder: String? = "/root/app", rev: String? = revision) =
            archive.replaceMissingCodexThread(id, rev, chat, folder, newThread)
        assertThrows(EtaHistoryConflict::class.java) { replace(local.copy(fullArchAccess = true)) }
        assertThrows(EtaHistoryConflict::class.java) { replace(folder = null) }
        assertThrows(EtaHistoryConflict::class.java) { replace(rev = null) }
        files.failNextIndexWrite = true
        assertThrows(IOException::class.java) { replace() }
        assertEquals(local, files.open().history(id).localCodex)
        replace()
        assertThrows(EtaHistoryConflict::class.java) { replace() }
        val reopened = files.open().history(id)
        assertEquals(local.copy(threadId = newThread), reopened.localCodex)
        assertEquals(revision, reopened.revision)
        assertEquals(firstTurn, reopened.messages)
        assertTrue(reopened.inFlight)
    }

    @Test
    fun lateOrFailedConsoleHandshakeDoesNotReplaceTheSavedChat() {
        val files = Files()
        val archive = files.open()
        val thread = "05050505-2222-4333-8444-555555555555"
        val start = archive.save(id, null, firstTurn, inFlight = true, localCodex = EtaLocalChat())
        val next = archive.save(id, start.revision, firstTurn, inFlight = true)
        assertThrows(EtaHistoryConflict::class.java) { archive.bindLocalThread(id, start.revision, EtaConsoleAgent.Codex, thread) }
        assertThrows(EtaHistoryConflict::class.java) { archive.bindLocalThread(id, next.revision, EtaConsoleAgent.Qwen, thread) }
        files.failNextIndexWrite = true
        assertThrows(IOException::class.java) { archive.bindLocalThread(id, next.revision, EtaConsoleAgent.Codex, thread) }
        assertEquals(EtaLocalChat(), files.open().history(id).localCodex)
    }

    @Test
    fun completedAndPendingStepsAreIndexOnlyBoundedAndRevisionChecked() {
        val files = Files()
        val archive = files.open()
        val local = EtaLocalChat()
        val start = archive.save(id, null, firstTurn, inFlight = true, localCodex = local)
        val partial = EtaSavedStep("Compile widget", false)
        files.writes.clear()
        archive.setRunStep(id, start.revision, partial)
        assertEquals(listOf("index-history.bin"), files.writes)
        assertEquals(partial, files.open().history(id).lastStep)

        val next = archive.save(id, start.revision, firstTurn + EtaMessage("tool", "output"), inFlight = true)
        assertEquals(partial, files.open().history(id).lastStep)
        assertThrows(EtaHistoryConflict::class.java) { archive.setRunStep(id, start.revision, null) }

        archive.setRunStep(id, next.revision, EtaSavedStep("Compile widget\nprivate tool output", true))
        assertEquals(EtaSavedStep("Compile widget", true), files.open().history(id).lastStep)
        assertFalse(files.contents.getValue("index-history.bin").contains("private tool output"))
        archive.setRunStep(id, next.revision, EtaSavedStep("a".repeat(95) + "🌙", false))
        assertEquals("a".repeat(95), files.open().history(id).lastStep?.label)
        archive.setRunStep(id, next.revision, null)
        assertNull(files.open().history(id).lastStep)
        archive.setRunStep(id, next.revision, partial)
        files.failNextIndexWrite = true
        assertThrows(IOException::class.java) { archive.finishRun(id, next.revision) }
        assertEquals(partial, files.open().history(id).lastStep)
        assertTrue(archive.finishRun(id, next.revision))
        assertNull(files.open().history(id).lastStep)
        assertEquals(local, files.open().history(id).localCodex)
        assertThrows(EtaHistoryConflict::class.java) { archive.setRunStep(id, next.revision, partial) }
    }

    @Test
    fun aNetworkPauseReopensInTheSameCodexThreadWithItsPartialWork() {
        val files = Files()
        val archive = files.open()
        val local = EtaLocalChat("05050505-2222-4333-8444-555555555555")
        val partial = firstTurn + EtaMessage("assistant", "Partial answer")
        val step = EtaSavedStep("Write widget", true)
        val start = archive.save(id, null, firstTurn, inFlight = true, localCodex = local)
        archive.setRunStep(id, start.revision, step)
        val paused = archive.save(id, start.revision, partial, inFlight = true, codexNetworkInterrupted = true)
        archive.setPinned(id, true)

        val restored = files.open().history(id)
        assertTrue(restored.inFlight)
        assertTrue(restored.codexNetworkInterrupted)
        assertEquals(local, restored.localCodex)
        assertEquals(partial, restored.messages)
        assertEquals(step, restored.lastStep)

        val continued = archive.save(id, paused.revision, partial + EtaMessage("user", "Continue"), inFlight = true)
        val running = files.open().history(id)
        assertFalse(running.codexNetworkInterrupted)
        assertEquals(local, running.localCodex)
        assertEquals(step, running.lastStep)
        assertTrue(archive.finishRun(id, continued.revision))
        assertFalse(files.open().history(id).inFlight)
    }

    @Test
    fun acceptingAResumeClearsTheOldNetworkPauseBeforeAnyNewReplyArrives() {
        val files = Files()
        val archive = files.open()
        val chat = EtaLocalChat("05050505-2222-4333-8444-555555555555")
        val start = archive.save(id, null, firstTurn, inFlight = true, localCodex = chat, codexNetworkInterrupted = true)
        val step = EtaSavedStep("Write widget", true)
        archive.setRunStep(id, start.revision, step)
        val pending = archive.save(id, start.revision, firstTurn + EtaMessage("user", "Continue", recoveryContinuation = true),
            inFlight = true, codexNetworkInterrupted = true)
        val before = files.open().history(id)
        assertTrue(before.codexNetworkInterrupted)
        assertThrows(EtaHistoryConflict::class.java) { archive.confirmCodexResume(id, start.revision) }
        files.writes.clear()
        archive.confirmCodexResume(id, pending.revision)
        archive.confirmCodexResume(id, pending.revision)
        assertEquals(listOf("index-history.bin"), files.writes)
        assertEquals(before.copy(codexNetworkInterrupted = false), files.open().history(id))
    }

    @Test
    fun reopeningKeepsPartialProgressAndFinishingOnlyWritesTheIndex() {
        val files = Files()
        val writer = files.open()
        val prompt = firstTurn.take(1)
        val start = writer.save(id, null, prompt, inFlight = true)
        val progress = prompt + EtaMessage("tool", "Already completed")
        val checkpoint = writer.save(id, start.revision, progress, inFlight = true)

        assertEquals(EtaHistorySnapshot(checkpoint.revision, progress, true), files.open().history(id))
        files.writes.clear()
        assertTrue(writer.finishRun(id, checkpoint.revision))
        assertEquals(listOf("index-history.bin"), files.writes)
        assertEquals(EtaHistorySnapshot(checkpoint.revision, progress), files.open().history(id))
        assertTrue(writer.finishRun(id, checkpoint.revision))
        assertEquals(listOf("index-history.bin"), files.writes)
    }

    @Test
    fun repeatedRecoveryKeepsOriginalFullRequestAndOnlyUsesAnImageFromTheInterruptedTurn() {
        val files = Files()
        val image = EtaAttachment.Image("reference.jpg", byteArrayOf(1))
        val earlier = EtaMessage("user", "Unrelated task", attachmentNames = listOf(image.name), imageAttachmentNames = listOf(image.name))
        val original = EtaMessage("user", "A".repeat(3_900) + " Keep the original bottom panel.", attachmentNames = listOf("notes.txt"))
        val continuation = EtaMessage("user", "Continue", recoveryContinuation = true)
        val rows = listOf(earlier, original) + List(5) { continuation }
        val rev = files.open().save(id, null, rows, inFlight = true).revision
        val reopened = files.open().history(id).messages
        assertEquals(original, etaInterruptedRequest(reopened))
        assertFalse(etaCheckpointReference(reopened, listOf(image)))

        val withImage = continuation.copy(attachmentNames = listOf(image.name), imageAttachmentNames = listOf(image.name))
        files.open().save(id, rev, rows + withImage, inFlight = true)
        val attached = files.open().history(id).messages
        assertEquals(original, etaInterruptedRequest(attached))
        assertTrue(etaCheckpointReference(attached, listOf(image)))
        assertFalse(etaCheckpointReference(attached, listOf(image.copy(name = "different.jpg"))))
    }

    @Test
    fun acknowledgedClarificationsSurviveReopenWithoutReplacingTaskOrImageReference() {
        val files = Files()
        val image = EtaAttachment.Image("desktop.jpg", byteArrayOf(1))
        val original = EtaMessage("user", "Create a separate page", attachmentNames = listOf(image.name), imageAttachmentNames = listOf(image.name))
        val clarification = EtaMessage("user", "Also add a KWGT clock", liveClarification = true)
        val rows = listOf(EtaMessage("user", "Past task"), EtaMessage("user", "Past clarification", liveClarification = true), original, clarification)
        files.open().save(id, null, rows, inFlight = true)

        val recovered = files.open().history(id).messages
        assertEquals(rows, recovered)
        assertEquals(original, etaInterruptedRequest(recovered))
        assertEquals(listOf(clarification.text), etaInterruptedClarifications(recovered))
        assertTrue(etaCheckpointReference(recovered, listOf(image)))
    }

    @Test
    fun workspaceIsScopedToItsChatAndSurvivesCheckpointAndProcessReopen() {
        val files = Files()
        val archive = files.open()
        val secondId = "22222222-2222-4333-8444-555555555555"
        val start = archive.save(id, null, firstTurn, inFlight = true, initialWorkspace = EtaWorkspace.HOME)
        archive.save(secondId, null, firstTurn)
        assertEquals(EtaWorkspace.HOME, files.open().history(id).workspace)
        assertNull(files.open().history(secondId).workspace)
        archive.setWorkspace(id, start.revision, EtaWorkspace.WIDGETS)
        assertTrue(files.open().history(id).inFlight)
        val updated = archive.save(id, start.revision, firstTurn, initialWorkspace = EtaWorkspace.HOME)
        assertEquals(EtaWorkspace.WIDGETS, files.open().history(id).workspace)
        assertThrows(EtaHistoryConflict::class.java) { archive.setWorkspace(id, start.revision, null) }
        archive.setWorkspace(id, updated.revision, null)
        assertNull(files.open().history(id).workspace)
        assertEquals(firstTurn, files.open().history(id).messages)
        assertThrows(IllegalArgumentException::class.java) { archive.setWorkspace(id, updated.revision, "relative") }
    }

    @Test
    fun staleCompletionCannotFinishANewerCheckpointOrReviveADeletedConversation() {
        val files = Files()
        val firstWindow = files.open()
        val secondWindow = files.open()
        val start = firstWindow.save(id, null, firstTurn, inFlight = true)
        val newer = secondWindow.save(id, start.revision, firstTurn + EtaMessage("user", "Follow-up"), inFlight = true)

        files.writes.clear()
        assertFalse(firstWindow.finishRun(id, start.revision))
        assertFalse(firstWindow.finishRun(id, null))
        assertTrue(secondWindow.history(id).inFlight)
        assertTrue(files.writes.isEmpty())

        secondWindow.save(id, newer.revision, emptyList())
        files.writes.clear()
        assertFalse(firstWindow.finishRun(id, newer.revision))
        assertFalse(firstWindow.finishRun(id, null))
        assertEquals(EtaHistorySnapshot(), files.open().history(id))
        assertTrue(files.writes.isEmpty())
    }

    @Test
    fun failedCompletionKeepsCheckpointAndMarkerForRetry() {
        val files = Files()
        val writer = files.open()
        val checkpoint = writer.save(id, null, firstTurn, inFlight = true)
        files.failNextIndexWrite = true

        assertThrows(IOException::class.java) { writer.finishRun(id, checkpoint.revision) }
        assertEquals(EtaHistorySnapshot(checkpoint.revision, firstTurn, true), files.open().history(id))
        assertTrue(writer.finishRun(id, checkpoint.revision))
        assertFalse(files.open().history(id).inFlight)
    }

    @Test
    fun staleWindowCannotReplaceOrClearANewerEditOrReviveAClearedChat() {
        val files = Files()
        val firstWindow = files.open()
        val secondWindow = files.open()
        val beforeCreation = secondWindow.history(id)
        assertNull(beforeCreation.revision)
        val initial = firstWindow.save(id, beforeCreation.revision, firstTurn)
        assertNotNull(initial.revision)
        assertThrows(EtaHistoryConflict::class.java) { secondWindow.save(id, beforeCreation.revision, firstTurn) }

        val older = secondWindow.history(id)
        assertEquals(initial.revision, older.revision)
        val edited = firstTurn + EtaMessage("user", "Second question")
        val newer = firstWindow.save(id, initial.revision, edited)
        assertNotEquals(older.revision, newer.revision)
        assertThrows(EtaHistoryConflict::class.java) { secondWindow.checkRevision(id, older.revision) }
        assertThrows(EtaHistoryConflict::class.java) { secondWindow.save(id, older.revision, firstTurn) }
        assertThrows(EtaHistoryConflict::class.java) { secondWindow.save(id, older.revision, emptyList()) }
        assertEquals(edited, secondWindow.history(id).messages)

        secondWindow.save(id, newer.revision, emptyList())
        assertThrows(EtaHistoryConflict::class.java) { firstWindow.save(id, newer.revision, edited) }
        assertTrue(files.open().history(id).messages.isEmpty())
        assertTrue(files.open().conversations().isEmpty())
    }

    @Test
    fun failedIndexWritePreservesReadableMessagesRevisionAndSummaryForEditsAndClears() {
        val files = Files()
        val writer = files.open()
        val committed = writer.save(id, null, firstTurn)
        val before = writer.conversations()

        for (replacement in listOf(firstTurn + EtaMessage("user", "New question"), emptyList())) {
            files.failNextIndexWrite = true
            assertThrows(IOException::class.java) { writer.save(id, committed.revision, replacement) }
            val reader = files.open()
            val persisted = reader.history(id)
            assertEquals(committed.revision, persisted.revision)
            assertEquals(firstTurn, persisted.messages)
            assertEquals(before, reader.conversations())
        }
    }

    @Test
    fun longConversationRoundTripsWhileDisplayHidesRawToolRows() {
        val files = Files()
        val turns = (1..190).flatMap { turn ->
            listOf(EtaMessage("user", "Question $turn"), EtaMessage("assistant", "Answer $turn"))
        }
        val transcript = turns.toMutableList().apply {
            add(1, EtaMessage("tool", "raw result", "wire data", EtaProviderId.DEEPSEEK))
        }
        val saved = files.open().save(id, null, transcript)

        val reloaded = files.open().history(id)
        assertEquals(saved.revision, reloaded.revision)
        assertEquals(transcript, reloaded.messages)
        assertEquals(turns, etaDisplayHistory(reloaded.messages))
    }

    @Test fun changingTheChatProfileKeepsTheOriginalHostOnEachToolRow() {
        val files = Files()
        val a = EtaConfig("secret-a", "model", EtaProviderId.CUSTOM, baseUrl = "https://a.example/v1")
        val b = a.copy(apiKey = "secret-b", baseUrl = "https://b.example/v1")
        fun turn(profile: EtaConfig, id: String) = listOf(
            EtaMessage("user", "Inspect $id"),
            EtaMessage("assistant", "Checking $id",
                """{"role":"assistant","content":"Checking $id","tool_calls":[{"id":"$id","function":{"name":"read","arguments":"{}"}}]}""",
                profile.provider, providerProfileKey = profile.profileKey),
            EtaMessage("tool", "private-$id", AgentConversationCodec.toolResultMessage(id, "private-$id").toString(),
                profile.provider, providerProfileKey = profile.profileKey),
        )
        val first = files.open().save(id, null, turn(a, "first"), profileKey = a.profileKey)
        val both = files.open().history(id).messages + turn(b, "second")
        files.open().save(id, first.revision, both, profileKey = b.profileKey)
        val reopened = files.open().history(id)
        assertEquals(b.profileKey, reopened.profileKey)
        assertEquals(both, reopened.messages)
        assertTrue(files.contents.values.none { "https" in it || "secret-" in it })
        fun restored(profile: String?) = AgentConversationCodec.restore(reopened.messages, b.provider, profile)
        assertEquals(listOf("private-second"), restored(b.profileKey).filter { it.getString("role") == "tool" }.map { it.getString("content") })
        assertEquals(listOf("private-first"), restored(a.profileKey).filter { it.getString("role") == "tool" }.map { it.getString("content") })
        assertTrue(restored(null).none { it.has("tool_calls") || it.has("tool_call_id") })
        assertTrue(restored(b.profileKey).any { it.getString("content") == "Checking first" && !it.has("tool_calls") })
    }

    @Test fun malformedOrMissingCustomProfileNeverAuthorizesPrivateHistory() {
        val files = Files()
        val profile = EtaConfig("", "model", EtaProviderId.CUSTOM, baseUrl = "https://a.example/v1")
        val row = EtaMessage("assistant", "Visible", """{"role":"assistant","content":"Visible","reasoning":"private"}""",
            profile.provider, providerProfileKey = "invalid-host")
        files.open().save(id, null, listOf(row, row.copy(providerProfileKey = profile.profileKey)))
        assertTrue(files.contents.values.none { "invalid-host" in it })
        files.contents.replaceAll { _, value -> value.replace(profile.profileKey, "invalid-host") }
        val reopened = files.open().history(id).messages
        assertTrue(reopened.all { it.providerProfileKey == null })
        assertTrue(AgentConversationCodec.restore(reopened, profile.provider, profile.profileKey).none { it.has("reasoning") })
    }

    @Test fun longRecoveryKeepsItsOwnRequestAndLatestClarification() {
        for (filler in listOf(List(60) { EtaMessage("assistant", "Step $it") }, listOf(EtaMessage("assistant", "x".repeat(132 * 1024))))) {
            val rows = firstTurn + EtaMessage("user", "Earlier detail", liveClarification = true) +
                EtaMessage("user", "Current request") + EtaMessage("user", "Latest detail", liveClarification = true) +
                EtaMessage("user", "Continue", recoveryContinuation = true) + filler + EtaMessage("assistant", "Last step")
            val restored = AgentConversationCodec.restore(rows, EtaProviderId.DEEPSEEK)
            assertEquals(listOf("Current request", "Latest detail", "Continue"),
                restored.filter { it.getString("role") == "user" }.map { it.getString("content") })
            assertEquals("Last step", restored.last().getString("content"))
        }
    }

    @Test
    fun keepsFullCliReplyAndOnlyBoundedDisplayActivityAfterReopenAndFollowUp() {
        val files = Files()
        val tail = "\nFinished 🚀"
        val reply = "あ".repeat(ETA_CLI_REPLY_LIMIT - tail.length) + tail
        val cards = (1..34).map { index -> EtaToolCard("Step $index", EtaToolStatus.Done, toolId = "live-only-$index") }
            .toMutableList().apply { set(lastIndex, last().copy(name = "c".repeat(100), text = "d".repeat(920))) }
        val first = listOf(EtaMessage("user", "Write a long answer"), EtaMessage("assistant", reply), EtaMessage("activity", "", journal = cards))
        val saved = files.open().save(id, null, first)

        val reader = files.open()
        val history = reader.history(id)
        val journal = history.messages.last().journal
        assertEquals(32, journal.size)
        assertEquals("Step 3", journal.first().name)
        assertEquals("c".repeat(96), journal.last().name)
        assertEquals("d".repeat(900), journal.last().text)
        assertTrue(journal.all { it.toolId == null && it.status == EtaToolStatus.Done })
        assertTrue(files.contents.values.none { "live-only-" in it })
        assertEquals("Write a long answer", reader.conversations().single().title)
        assertEquals(reply.etaTextPrefix(140), reader.conversations().single().preview)
        assertEquals(first.take(2), history.messages.take(2))

        val followUp = listOf(EtaMessage("user", "Good, what next?"), EtaMessage("assistant", "Next steps"))
        reader.save(id, saved.revision, retainEtaTranscript(history.messages) + followUp)
        val restored = files.open().history(id).messages
        assertEquals(history.messages + followUp, restored)
        assertEquals(restored, etaDisplayHistory(restored))
        assertEquals(1, etaDisplayHistory(restored).count { it.text == reply })

        val short = listOf(EtaMessage("user", "Hello"), history.messages.last(), EtaMessage("assistant", "Done"))
        assertEquals(listOf("user", "assistant"), AgentConversationCodec.restore(short, EtaProviderId.OPENAI).map { it.getString("role") })
    }

    @Test
    fun attachmentOnlyMessageSurvivesReopeningWithFileNamesAndNoContent() {
        val files = Files()
        val archive = files.open()
        val photo = EtaAttachment.Image("Домашний экран.jpg", byteArrayOf(91, 73, 24))
        val textFile = EtaAttachment.Text("layout.owl", "local payload that must not enter the archive")
        val names = listOf(photo.name, textFile.name)
        val user = EtaMessage("user", "", attachmentNames = names)
        archive.save(id, null, listOf(user))

        val reloaded = files.open()
        assertEquals(listOf(user), reloaded.history(id).messages)
        assertEquals(listOf(user), etaDisplayHistory(reloaded.history(id).messages))
        assertEquals("Домашний экран.jpg, layout.owl", reloaded.conversations().single().title)
        assertTrue(files.contents.values.none { "local payload" in it || "W0kY" in it })
        assertTrue("local payload" !in textFile.toString())
        val wire = AgentConversationCodec.restore(reloaded.history(id).messages, EtaProviderId.OPENAI).single()
        assertEquals("[Previously attached files (names only; contents are not part of this turn): Домашний экран.jpg, layout.owl]", wire.getString("content"))
    }

    @Test
    fun oversizedUpdateLeavesPreviousConversationReadable() {
        val files = Files()
        val writer = files.open()
        val before = writer.save(id, null, firstTurn)
        val tooLarge = firstTurn + EtaMessage("user", "x".repeat(8 * 1024 * 1024 + 1))

        assertThrows(Exception::class.java) { writer.save(id, before.revision, tooLarge) }

        val persisted = files.open().history(id)
        assertEquals(before.revision, persisted.revision)
        assertEquals(firstTurn, persisted.messages)
    }
}
