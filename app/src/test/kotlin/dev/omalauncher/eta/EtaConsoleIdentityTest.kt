package dev.omalauncher.eta

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class EtaConsoleIdentityTest {
    private val session = UUID.randomUUID().toString()
    private val thread = UUID.randomUUID().toString()
    private val first = EtaConfig("key-test-1", "tiny", EtaProviderId.OPENAI)
    private val second = EtaConfig("key-test-2", "big", EtaProviderId.OPENAI)
    private val old = EtaProfiles(first.profileKey, listOf(first, second))
    private val switched = old.copy(selected = second.profileKey)
    private val removed = EtaProfiles(second.profileKey, listOf(second))
    private val pinned = EtaConsoleSettings("test-codex", "xhigh")
    private val permanent = EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always)
    private val chat = permanent.applyTo(EtaLocalChat(settings = pinned))
    private val bodies = mutableMapOf<String, ByteArray>()
    private val entries = mutableMapOf<String, String>()
    private fun drafts() = EtaDraftStorage("history.bin", Any(), { name, _ -> bodies[name] },
        { name, data -> bodies[name] = data }, { bodies.remove(it) }, { bodies.keys.toList() })
    private fun history() = EtaConversationArchive("history.bin", { name, _ -> entries[name] },
        { name, data -> entries[name] = data }, { entries.remove(it) })

    @Test fun permanentAndroidAndReasoningSurviveFirstMessageThenReopenWithQueuedPrompt() {
        val seed = EtaDraft(text = "first", localChat = chat)
        drafts().save(session, seed)
        val restored = requireNotNull(drafts().load(session))
        assertEquals(seed, restored)
        val local = requireNotNull(restored.localChat)
        assertEquals(permanent, local.savedAccess)
        assertTrue(local.savedAccess.validScope)
        assertTrue(local.savedAccess.mode.supportedBy(local.agent, nativeRoot = true))
        assertTrue(local.restoreCliPermissions)
        val before = old.boundConversation(restored.profileKey, false, local.agent)
        assertNull(before)
        assertEquals(before, switched.boundConversation(restored.profileKey, true, local.agent))
        val sent = listOf(EtaMessage("user", restored.text), EtaMessage("assistant", "ok"))
        history().save(session, null, sent, localCodex = local.copy(threadId = thread))
        val queue = EtaQueuedMessage(UUID.randomUUID().toString(), "next", emptyList())
        drafts().save(session, EtaDraft(queued = queue))
        val snapshot = history().history(session)
        val reopened = requireNotNull(snapshot.localCodex)
        val composer = requireNotNull(drafts().load(session))
        val key = etaRestoredProfile(snapshot.profileKey, composer.profileKey, snapshot.revision != null)
        assertEquals(local.copy(threadId = thread), reopened)
        assertEquals(permanent, reopened.savedAccess)
        assertEquals(pinned, reopened.settings)
        assertEquals(before, removed.boundConversation(key, true, reopened.agent))
        assertEquals(queue, composer.queued)
        assertTrue(requireNotNull(composer.queued).stillPending(snapshot.messages))
        assertFalse(queue.stillPending(sent + EtaMessage("user", queue.text, requestId = queue.id)))
    }

    @Test fun offlineFirstPromptInDefaultModeDoesNotPickUpAnApiAccountOnReconnect() {
        val queue = EtaQueuedMessage(UUID.randomUUID().toString(), "queued", emptyList(), delivery = EtaQueueDelivery.OnReconnect)
        drafts().save(session, EtaDraft(localChat = EtaLocalChat(settings = pinned), queued = queue))
        val restored = requireNotNull(drafts().load(session))
        val local = requireNotNull(restored.localChat)
        assertEquals(EtaAccessGrant(), local.savedAccess)
        assertTrue(requireNotNull(restored.queued).shouldSendOnReconnect(emptyList(), EtaNetworkStatus.Available, true, true))
        assertFalse(queue.copy(delivery = EtaQueueDelivery.VerifyDelivery).stillPending(emptyList()))
        assertNull(old.boundConversation(restored.profileKey, false, local.agent))
        assertNull(removed.boundConversation(restored.profileKey, true, local.agent))
    }

    @Test fun explicitAccountStaysBoundAcrossDraftAndQueueAndNoOtherAccountTakesOver() {
        drafts().save(session, EtaDraft(text = "test", profileKey = first.conversationKey, localChat = chat))
        val seed = requireNotNull(drafts().load(session))
        val agent = requireNotNull(seed.localChat).agent
        val key = etaRestoredProfile(null, seed.profileKey, false)
        assertEquals(first, old.boundConversation(key, false, agent))
        assertEquals(first, switched.boundConversation(key, true, agent))
        assertNull(removed.boundConversation(key, true, agent))
        assertNull(removed.boundConversation(key, false, agent))
        assertEquals(second, removed.boundConversation(null, false, null))
        assertNull(removed.boundConversation(null, true, null))
        history().save(session, null, listOf(EtaMessage("user", seed.text)), localCodex = chat, profileKey = key)
        val snapshot = history().history(session)
        val reopened = etaRestoredProfile(snapshot.profileKey, second.conversationKey, true)
        assertEquals(key, reopened)
        assertEquals(first, switched.boundConversation(reopened, true, agent))
    }

    @Test fun explicitDraftOverrideDoesNotReassignUnownedArchivedCliHistory() {
        val next = EtaQueuedMessage(UUID.randomUUID().toString(), "follow-up", emptyList())
        drafts().save(session, EtaDraft(profileKey = first.conversationKey, queued = next))
        history().save(session, null, listOf(EtaMessage("user", "first")), localCodex = chat)
        val snapshot = history().history(session)
        val key = etaRestoredProfile(snapshot.profileKey, drafts().load(session)?.profileKey, true)
        assertNull(key)
        assertNull(switched.boundConversation(key, true, snapshot.localCodex?.agent))
    }
}
