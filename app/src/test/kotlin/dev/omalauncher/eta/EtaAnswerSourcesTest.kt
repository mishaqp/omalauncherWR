package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAnswerSourcesTest {
    private val id = "11111111-2222-4333-8444-555555555555"
    private val fork = "55555555-2222-4333-8444-555555555555"
    private val files = mutableMapOf<String, String>()
    private val archive = EtaConversationArchive("history.bin", { key, _ -> files[key] },
        { key, body -> files[key] = body }, { files.remove(it) })
    private val profile = EtaConfig("one", "test", EtaProviderId.OPENAI).conversationKey
    private val prompt = EtaMessage("user", "Question", requestId = id, artifactTurnId = id, attachmentNames = listOf("private.txt"))
    private val answer = EtaMessage("assistant", "Answer")
    private val log = EtaMessage("activity", "", journal = listOf(EtaToolCard("arch_run", EtaToolStatus.Done, "private")))

    private fun call(name: String, path: String, token: String = "r"): EtaMessage {
        val args = JSONObject().put("path", path).put("file", path).put("paths", JSONArray(listOf(path)))
        val tool = JSONObject().put("id", token).put("function", JSONObject().put("name", name).put("arguments", args.toString()))
        return EtaMessage("assistant", "", JSONObject().put("tool_calls", JSONArray().put(tool)).toString(), EtaProviderId.OPENAI,
            providerProfileKey = profile)
    }

    private fun result(ok: Boolean, token: String = "r", value: Any = "read"): EtaMessage {
        val body = JSONObject().put("ok", ok).put("result", value).toString()
        val wire = JSONObject().put("tool_call_id", token).put("content", body)
        return EtaMessage("tool", body, wire.toString(), EtaProviderId.OPENAI, providerProfileKey = profile)
    }

    @Test fun onlyCompletedReadsWithinTheAnswerTurnContributeFiles() {
        val messages = listOf(prompt, call("arch_read_file", "src/File.kt"), result(true),
            call("arch_write_file", "written"), result(true), call("owl_read", "blocked.owl"), result(false),
            call("arch_read_file", "other"), result(true, "wrong"), call("arch_read_file", "wrong-profile"),
            result(true).copy(providerProfileKey = "other"), call("owl_read", "clock.owl"), result(true), answer, log, prompt, answer)
        val rows = EtaSourceHistory(messages).collect(etaDisplayHistory(messages))
        assertEquals(setOf(1), rows.keys)
        assertEquals(listOf("src/File.kt", "clock.owl"), rows[1]?.map { it.value })
    }

    @Test fun batchReadRequiresExplicitProofForEachMatchedPath() {
        val output = JSONObject().put("files", JSONArray()
            .put(JSONObject().put("path", "found").put("ok", true))
            .put(JSONObject().put("path", "forged").put("ok", true))
            .put(JSONObject().put("path", "missing").put("ok", false)))
        val messages = listOf(prompt, call("arch_read_files", "found"), result(false, value = output), answer)
        assertEquals(listOf("found"), EtaSourceHistory(messages).collect(etaDisplayHistory(messages))[1]?.map { it.value })
    }

    @Test fun providerCitationsAreSeparateFromOrdinaryLinksAndIgnoreHiddenFields() {
        val citations = JSONArray(listOf("https://source.example/a", "file:///etc/test", "https://me:password@test.com"))
            .let { data -> JSONArray(List(data.length()) { JSONObject().put("type", "url_citation").put("url", data.getString(it)) }) }
        val piece = JSONObject().put("type", "output_text").put("annotations", citations)
        val message = JSONObject().put("type", "message").put("role", "assistant").put("content", JSONArray().put(piece))
        val response = answer.copy(providerOrigin = EtaProviderId.CODEX, providerMessage =
            JSONObject().put(ETA_CODEX_OUTPUT, JSONArray().put(message)).toString())
        val raw = listOf(prompt, response)
        val verified = EtaSourceHistory(raw).collect(etaDisplayHistory(raw))[1].orEmpty()
        val markdown = parseEtaMarkdown("[duplicate](https://source.example/a)\n\n> [extra](https://link.example)\n\n`https://hidden.com`")
        val sources = etaAnswerSources(verified, markdown)
        assertEquals(listOf(EtaAnswerSourceKind.Citation, EtaAnswerSourceKind.Link), sources.map { it.kind })
        assertEquals(listOf("https://source.example/a", "https://link.example"), sources.map { it.value })
        assertTrue(EtaSourceHistory(listOf(response.copy(providerMessage = "{"))).collect(listOf(answer)).isEmpty())
    }

    @Test fun branchingCopiesOnlyTheVisiblePrefixAndNeverCarriesExecutionOrAccess() {
        val local = EtaLocalChat(threadId = id, restoreCliPermissions = true,
            settings = EtaConsoleSettings(model = "model"), savedPolicy = EtaAccessMode.Android)
        val source = listOf(prompt, log, answer, prompt.copy(text = "later"), answer)
        val revision = archive.save(id, null, source, initialWorkspace = "/root/project", localCodex = local).revision!!
        val vault = object : EtaPrivateFiles {
            override fun read(name: String, maxBytes: Int) = files[name]?.encodeToByteArray()?.also { require(it.size <= maxBytes) }
            override fun write(name: String, bytes: ByteArray) { files[name] = bytes.decodeToString() }
            override fun delete(name: String) { files.remove(name) }
            override fun names() = files.keys.toList()
            override fun <T> locked(action: () -> T) = action()
        }
        val journal = listOf(EtaAccessEntry(1L, EtaAccessMode.Android, EtaAccessEvent.Tool, local.agent, EtaToolCategory.Write))
        EtaAccessJournal(vault, id).save(journal)
        val operations = listOf(EtaRecoveryStep("req:1", "arch_run", EtaToolStatus.Done))
        EtaRecoveryJournal(vault).save(id, operations)
        val original = archive.history(id)
        archive.branchConversation(id, fork, revision, 2, null, local.agent)
        val child = archive.history(fork)
        assertEquals(listOf(EtaMessage("user", "Question"), answer), etaDisplayHistory(child.messages))
        val handoff = etaContextWindow(child.messages)
        assertTrue(handoff.rows.isEmpty())
        val brief = requireNotNull(handoff.brief)
        assertTrue(brief.contains("Question"))
        assertTrue(brief.contains("Answer"))
        assertFalse(brief.contains("later"))
        assertFalse(brief.contains("private"))
        assertTrue(child.messages.all { it.requestId == null && it.journal.isEmpty() && it.attachmentNames.isEmpty() })
        assertEquals(EtaLocalChat(agent = local.agent, settings = local.settings), child.localCodex)
        assertEquals("/root/project", child.workspace)
        assertFalse(child.inFlight)
        assertNull(child.lastStep)
        assertNull(child.retry)
        assertEquals(original, archive.history(id))
        assertEquals(operations, EtaRecoveryJournal(vault).load(id))
        assertTrue(EtaRecoveryJournal(vault).load(fork).isEmpty())
        assertEquals(journal, EtaAccessJournal(vault, id).load())
        assertTrue(EtaAccessJournal(vault, fork).load().isEmpty())
        assertThrows(EtaHistoryConflict::class.java) { archive.branchConversation(id, fork, revision, 2, null, local.agent) }
        assertEquals(child, archive.history(fork))
    }

    @Test fun branchesRejectChangedAndPendingRequestsAndOtherAccounts() {
        val rows = listOf(prompt, answer)
        val original = archive.save(id, null, rows, inFlight = true, profileKey = profile).revision!!
        assertThrows(EtaHistoryConflict::class.java) { archive.branchConversation(id, fork, original, 1, profile, null) }
        val revision = archive.save(id, original, rows, profileKey = profile).revision!!
        assertThrows(EtaHistoryConflict::class.java) { archive.branchConversation(id, fork, original, 1, profile, null) }
        assertThrows(EtaHistoryConflict::class.java) { archive.branchConversation(id, fork, revision, rows.size, profile, null) }
        assertThrows(EtaHistoryConflict::class.java) { archive.branchConversation(id, fork, revision, 1, "other", null) }
        assertNull(archive.history(fork).revision)
        archive.branchConversation(id, fork, revision, 1, profile, null)
        assertEquals(profile, archive.history(fork).profileKey)
        assertNull(etaContextWindow(archive.history(fork).messages).brief)
        assertTrue(archive.history(fork).messages.all { it.requestId == null && it.providerMessage == null })
    }

    @Test fun branchThroughAUserMessageKeepsOnlyPlainVisibleContextAndDoesNotRunIt() {
        val selected = prompt.copy(text = "Revise", requestId = fork, artifactTurnId = fork, liveClarification = true)
        val rows = listOf(prompt, call("arch_run", "private"), result(true), log, answer, selected, answer.copy(text = "Later"))
        val revision = archive.save(id, null, rows, profileKey = profile).revision!!
        val source = archive.history(id)
        assertThrows(EtaHistoryConflict::class.java) { archive.branchConversation(id, fork, revision, 1, profile, null) }
        archive.branchConversation(id, fork, revision, 3, profile, null)
        val copy = archive.history(fork)
        assertEquals(listOf(EtaMessage("user", "Question"), answer, EtaMessage("user", "Revise")), copy.messages)
        assertEquals(profile, copy.profileKey)
        assertFalse(copy.inFlight)
        assertNull(copy.retry)
        assertNull(copy.lastStep)
        assertEquals(source, archive.history(id))
        archive.save(fork, copy.revision, copy.messages + EtaMessage("user", "Another message"))
        assertEquals(source, archive.history(id))
    }

    @Test fun firstMessageBranchesCanKeepAnExplicitModelChangeWithinTheSameAccount() {
        val revision = archive.save(id, null, listOf(prompt.copy(text = ""), answer), profileKey = profile).revision!!
        val other = EtaConfig("other", "test", EtaProviderId.OPENAI).conversationKey
        val wrongProvider = EtaConfig("one", "test", EtaProviderId.OPENROUTER).conversationKey
        for (invalid in listOf(other, wrongProvider, null)) {
            assertThrows(EtaHistoryConflict::class.java) { archive.branchConversation(id, fork, revision, 0, invalid, null) }
        }
        val selected = EtaConfig("one", "new", EtaProviderId.OPENAI).conversationKey
        archive.branchConversation(id, fork, revision, 0, selected, null)
        assertEquals(listOf(EtaMessage("user", "private.txt")), archive.history(fork).messages)
        assertEquals(selected, archive.history(fork).profileKey)
        assertEquals(profile, archive.history(id).profileKey)
    }

    @Test fun aBranchMustMatchTheReviewedMessageAndKeepsItsOwnTitle() {
        val revision = archive.save(id, null, listOf(prompt, answer), profileKey = profile).revision!!
        assertThrows(EtaHistoryConflict::class.java) {
            archive.branchConversation(id, fork, revision, 1, profile, null, answer.copy(text = "Old reply"))
        }
        assertNull(archive.history(fork).revision)
        val branch = archive.branchConversation(id, fork, revision, 1, profile, null, answer, "Branch · Answer")
        val child = archive.history(fork)
        archive.save(fork, branch.revision, child.messages + EtaMessage("user", "Follow-up"))
        assertEquals("Branch · Answer", archive.conversations().first { it.id == fork }.title)
        assertEquals("Question", archive.conversations().first { it.id == id }.title)
    }

    @Test fun aLegacyArchGrantDoesNotFollowAConversationBranch() {
        val root = EtaLocalChat(threadId = id, restoreCliPermissions = true, fullArchAccess = true)
        val rows = listOf(prompt.copy(text = ""), answer)
        val revision = archive.save(id, null, rows, localCodex = root).revision!!
        archive.branchConversation(id, fork, revision, 1, null, root.agent)
        assertEquals(EtaLocalChat(), archive.history(fork).localCodex)
        assertEquals(EtaMessage("user", "private.txt"), archive.history(fork).messages.first())
        assertEquals(root, archive.history(id).localCodex)
    }

    @Test fun sourceRecordsNeverFollowReplacedMessagesOrMalformedCalls() {
        val messages = listOf(prompt, call("arch_read_file", "src/File.kt"), result(true), answer)
        val source = EtaSourceHistory(messages)
        assertTrue(source.collect(listOf(prompt, answer.copy(text = "Different"))).isEmpty())
        assertTrue(source.collect(emptyList()).isEmpty())
        val broken = listOf(prompt, call("arch_read_file", "fake").copy(providerMessage = "{"), result(true), answer)
        assertTrue(EtaSourceHistory(broken).collect(etaDisplayHistory(broken)).isEmpty())
    }

    @Test fun selectedMemoryIsPlainOrderedTextWithNoArchivedOperations() {
        val messages = listOf(prompt, log, answer, EtaMessage("tool", "private"))
        assertEquals("Question\n\nAnswer", etaMemoryExcerpt(messages, linkedSetOf(3, 2, 1, 0)))
        assertEquals("old\n\nnew", etaAppendMemory("old", "new"))
        assertNull(etaAppendMemory("old", " "))
        assertNull(etaAppendMemory("x".repeat(3998), "я"))
        assertNull(etaAppendMemory("old", "bad\u0000"))
    }
}
