package dev.omalauncher.eta

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAccessTest {
    private val chat = "1737e80a-7285-49c7-aec9-485abc5adff1"
    private val other = "55555555-2222-4333-8444-555555555555"
    private val base = EtaLocalChat(threadId = other)

    @Test fun oneTaskAndChatDurationsExpireAtDifferentBoundaries() {
        for (mode in EtaAccessMode.entries - EtaAccessMode.Default - EtaAccessMode.Android) {
            val task = EtaAccessGrant(mode, EtaAccessScope.Task)
            val untilClose = EtaAccessGrant(mode, EtaAccessScope.Chat)
            val permanent = EtaAccessGrant(mode, EtaAccessScope.Always)
            assertEquals(EtaAccessGrant(), task.afterTask())
            assertEquals(untilClose, untilClose.afterTask())
            assertEquals(EtaAccessGrant(), untilClose.afterLeaving())
            assertEquals(permanent, permanent.afterTask().afterLeaving())
        }
    }

    @Test fun temporaryModesClearAPreviouslySavedRootGrant() {
        val permanent = EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always).applyTo(base)
        for (scope in listOf(EtaAccessScope.Task, EtaAccessScope.Chat)) {
            for (mode in EtaAccessMode.entries) {
                val local = EtaAccessGrant(mode, scope).applyTo(permanent)
                val json = encodeEtaLocalChat(local)
                assertFalse(json.has("full_arch_access"))
                assertFalse(json.has("access_v1"))
                val saved = decodeEtaLocalChat(json)!!
                assertEquals(EtaAccessGrant(), saved.savedAccess)
                assertEquals(other, saved.threadId)
                assertTrue(saved.restoreCliPermissions)
            }
        }
    }

    @Test fun reducingFullAccessDisablesTheOldGrantBeforeStorageCanFail() {
        val root = EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always)
        val arch = EtaAccessGrant(EtaAccessMode.Arch, EtaAccessScope.Always)
        for (next in listOf(EtaAccessGrant(), EtaAccessGrant(EtaAccessMode.Auto), EtaAccessGrant(EtaAccessMode.ReadOnly))) {
            assertTrue(root.revokesBeforeSaving(next))
            assertTrue(arch.revokesBeforeSaving(next))
        }
        assertTrue(root.revokesBeforeSaving(arch))
        assertTrue(root.revokesBeforeSaving(root.copy(scope = EtaAccessScope.Task)))
        assertFalse(EtaAccessGrant().revokesBeforeSaving(root))
        assertTrue(arch.revokesBeforeSaving(EtaAccessGrant(EtaAccessMode.Android)))
        assertFalse(arch.revokesBeforeSaving(arch))
    }

    @Test fun onlyExplicitPermanentRootSurvivesTasksAndReopening() {
        val persistent = EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always)
        assertTrue(persistent.validScope)
        assertFalse(persistent.temporary)
        assertEquals(persistent, persistent.afterTask().afterTask().afterLeaving())
        for (scope in listOf(EtaAccessScope.Task, EtaAccessScope.Chat)) {
            val root = EtaAccessGrant(EtaAccessMode.Android, scope)
            assertEquals(EtaAccessGrant(), root.afterTask())
            assertEquals(EtaAccessGrant(), root.afterLeaving())
            assertEquals(EtaAccessGrant(), root.applyTo(base).savedAccess)
        }
    }

    @Test fun olderOrIncompleteRootGrantsNeverActivate() {
        for (agent in EtaConsoleAgent.entries) {
            val thread = if (agent == EtaConsoleAgent.OpenCode) "ses_123456789abcABCDEFGHIJKLMN" else other
            val data = JSONObject().put("agent", agent.bin).put("thread_id", thread)
                .put("access_v1", JSONObject().put("agent", agent.bin).put("mode", "Android"))
            val local = decodeEtaLocalChat(data)!!
            assertEquals(EtaAccessGrant(), local.savedAccess)
            assertTrue(local.restoreCliPermissions)
            assertEquals(thread, local.threadId)
            assertFalse(encodeEtaLocalChat(local).has("access_v1"))
            for (badScope in listOf("Task", "Chat", "always", "", true)) {
                data.getJSONObject("access_v1").put("scope", badScope)
                assertEquals(EtaAccessGrant(), decodeEtaLocalChat(data)!!.savedAccess)
            }
            data.getJSONObject("access_v1").put("scope", "Always")
            data.put("agent", EtaConsoleAgent.entries.first { it != agent }.bin)
            assertThrows(IOException::class.java) { decodeEtaLocalChat(data) }
        }
    }

    @Test fun legacyFullArchDoesNotBecomeAndroidRoot() {
        val local = decodeEtaLocalChat(JSONObject("""{"agent":"codex","full_arch_access":true}"""))!!
        assertEquals(EtaAccessGrant(EtaAccessMode.Arch, EtaAccessScope.Always), local.savedAccess)
        assertFalse(local.savedAccess.mode.android)
        assertTrue(EtaAccessGrant().applyTo(local).restoreCliPermissions)
    }

    @Test fun permanentModesKeepTheirAgentAndCannotMigrateBetweenAgents() {
        for (agent in EtaConsoleAgent.entries) {
            for (mode in EtaAccessMode.entries - EtaAccessMode.Default) {
                if (!mode.supportedBy(agent, nativeRoot = true)) continue
                val grant = EtaAccessGrant(mode, EtaAccessScope.Always)
                val json = encodeEtaLocalChat(grant.applyTo(EtaLocalChat(agent = agent)))
                assertEquals(grant, decodeEtaLocalChat(json)!!.savedAccess)
                if (mode == EtaAccessMode.Auto || mode.android) {
                    assertFalse(json.has("full_arch_access"))
                    json.put("agent", EtaConsoleAgent.entries.first { it != agent }.bin)
                    assertThrows(IOException::class.java) { decodeEtaLocalChat(json) }
                }
            }
        }
    }

    @Test fun rootIsUnavailableInUnsupportedBuildsAndReadOnlyIsNeverSimulated() {
        for (agent in EtaConsoleAgent.entries) assertFalse(EtaAccessMode.Android.supportedBy(agent, nativeRoot = false))
        assertFalse(EtaAccessMode.ReadOnly.supportedBy(EtaConsoleAgent.OpenCode, nativeRoot = true))
        assertTrue(EtaAccessMode.ReadOnly.supportedBy(EtaConsoleAgent.Qwen, nativeRoot = false))
        assertTrue(EtaAccessMode.ReadOnly.supportedBy(EtaConsoleAgent.Codex, nativeRoot = false))
    }

    @Test fun grantRevokePreservesActiveThreadAndDoesNotAffectOtherConversations() {
        val text = mutableMapOf<String, String>()
        fun store() = EtaConversationArchive("history.bin", { key, _ -> text[key] },
            { key, value -> text[key] = value }, { text.remove(it) })
        val rows = listOf(EtaMessage("user", "question"), EtaMessage("assistant", "reply"))
        val revision = store().save(chat, null, rows, localCodex = base).revision
        store().save(other, null, rows, localCodex = base)
        val grant = EtaAccessGrant(EtaAccessMode.Arch, EtaAccessScope.Always)
        assertThrows(EtaHistoryConflict::class.java) { store().setLocalAccess(chat, "stale", grant) }
        assertThrows(EtaHistoryConflict::class.java) { store().setLocalAccess(chat, revision, grant, EtaConsoleAgent.Qwen) }
        store().setLocalAccess(chat, revision, grant)
        assertEquals(grant, store().history(chat).localCodex!!.savedAccess)
        assertEquals(base, store().history(other).localCodex)
        store().setLocalAccess(chat, revision, EtaAccessGrant())
        assertEquals(base.copy(restoreCliPermissions = true), store().history(chat).localCodex)
        assertEquals(rows, store().history(chat).messages)
    }

    @Test fun inheritedRootLeavesOnlyThePermissionResetOnNewAndExistingThreads() {
        for (existing in listOf(false, true)) {
            val text = mutableMapOf<String, String>()
            fun store() = EtaConversationArchive("history.bin", { key, _ -> text[key] },
                { key, value -> text[key] = value }, { text.remove(it) })
            val rows = listOf(EtaMessage("user", "question"))
            val previous = if (existing) store().save(chat, null, rows, localCodex = base).revision else null
            val original = if (existing) base else EtaLocalChat()
            val inherited = etaEffectiveAccess(original.savedAccess, null, blocked = false, agentRoot = true)
            assertEquals(EtaAccessMode.Android, inherited.mode)
            if (existing) {
                assertThrows(EtaHistoryConflict::class.java) { store().prepareInheritedRoot(chat, "stale", original) }
                assertEquals(original, store().history(chat).localCodex)
            }
            val active = store().prepareInheritedRoot(chat, previous, original)
            assertEquals(original.copy(restoreCliPermissions = true), active)
            if (existing) assertEquals(active, store().history(chat).localCodex)
            val revision = store().save(chat, previous, rows, inFlight = true, localCodex = active).revision!!
            if (!existing) store().bindLocalThread(chat, revision, base.agent, other)
            val expected = base.copy(restoreCliPermissions = true)
            assertEquals(expected, store().history(chat).localCodex)
            store().checkCodexRun(chat, revision, expected, null)
            store().save(chat, revision, rows, localCodex = base)
            val resumed = store().history(chat).localCodex!!
            assertEquals(expected, resumed)
            assertEquals(EtaAccessGrant(), etaEffectiveAccess(resumed.savedAccess, null, blocked = false, agentRoot = false))
            val wire = mutableListOf<JSONObject>()
            val codex = EtaLocalCodexProtocol { wire += JSONObject(it) }
            codex.open(resumed.threadId, "/root", "", inheritApprovalOnResume = resumed.restoreCliPermissions)
            codex.read(JSONObject().put("id", wire.single().getInt("id")).put("result", JSONObject()).toString())
            assertEquals("thread/start", wire.last().getString("method"))
            assertTrue(wire.last().getJSONObject("params").getBoolean("ephemeral"))
        }
    }

    @Test fun persistentRootSurvivesAnotherTurnButNotRevocationOrANewChat() {
        val text = mutableMapOf<String, String>()
        fun store() = EtaConversationArchive("history.bin", { key, _ -> text[key] },
            { key, value -> text[key] = value }, { text.remove(it) })
        val rows = listOf(EtaMessage("user", "question"), EtaMessage("assistant", "reply"))
        val revision = store().save(chat, null, rows, localCodex = base).revision
        store().save(other, null, rows, localCodex = base)
        val grant = EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always)
        assertThrows(EtaHistoryConflict::class.java) { store().setLocalAccess(chat, revision, grant, EtaConsoleAgent.Qwen) }
        store().setLocalAccess(chat, revision, grant, base.agent)
        assertEquals(grant, store().history(chat).localCodex!!.savedAccess)
        val next = store().save(chat, revision, rows + rows, localCodex = base).revision
        val active = store().history(chat).localCodex!!
        assertEquals(grant, active.savedAccess)
        assertEquals(base, store().history(other).localCodex)
        store().setLocalAccess(chat, next, EtaAccessGrant(), base.agent)
        store().save(chat, next, rows + rows + rows, localCodex = active)
        assertEquals(base.copy(restoreCliPermissions = true), store().history(chat).localCodex)
    }

    @Test fun journalKeepsBoundedMetadataSeparatelyPerChat() {
        val data = mutableMapOf<String, ByteArray>()
        val vault = object : EtaPrivateFiles {
            override fun read(name: String, maxBytes: Int) = data[name]?.also { require(it.size <= maxBytes) }
            override fun write(name: String, bytes: ByteArray) { data[name] = bytes }
            override fun delete(name: String) { data.remove(name) }
            override fun names() = data.keys.toList()
            override fun <T> locked(action: () -> T) = action()
        }
        val journal = EtaAccessJournal(vault, chat)
        val entries = (120L downTo 1L).map { time ->
            EtaAccessEntry(time, EtaAccessMode.Android, EtaAccessEvent.Tool, EtaConsoleAgent.Codex, EtaToolCategory.Write)
        }
        journal.save(entries)
        assertEquals(entries.take(EtaAccessJournal.LIMIT), journal.load())
        assertTrue(EtaAccessJournal(vault, other).load().isEmpty())
        assertFalse(data.values.single().decodeToString().contains("prompt"))
        journal.save(emptyList())
        assertTrue(journal.load().isEmpty())
    }
}
