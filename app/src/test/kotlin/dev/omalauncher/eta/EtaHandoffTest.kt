package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaHandoffTest {
    private val first = EtaConfig("key-one", "same")
    private val other = EtaConfig("key-two", "same")
    private val labels = EtaBriefLabels("Goal", "Summary", "Recent", "Files", "Tools")
    private val api = EtaHandoffBinding(null, first.conversationKey, "widget.owl", "/root/project")
    private val cli = api.copy(console = EtaConsoleAgent.Codex, account = null)

    @Test fun onlyVisibleExcerptsAppearAndCredentialsAreMaskedBeforeTrimming() {
        val history = listOf(EtaMessage("user", "first goal", attachmentNames = listOf("private.pdf")),
            EtaMessage("system", "system instructions"), EtaMessage(ETA_CONTEXT_BRIEF_ROLE, "saved context"),
            EtaMessage("activity", "command"), EtaMessage("assistant", "a".repeat(421) + "key-one" + "b".repeat(300),
                providerMessage = "private", providerProfileKey = first.conversationKey),
            EtaMessage("user", "new goal", quote = EtaQuote(1, "7".repeat(64), "quoted data")),
            EtaMessage("user", "hidden resume", recoveryContinuation = true),
            EtaMessage("assistant", "reply key-two\u200B"))
        val text = etaVisibleHandoff(history, labels, listOf(first, other))
        assertTrue("first goal" in text && "new goal" in text && "reply [redacted]" in text)
        for (blocked in listOf("saved context", "command", "system instructions", "key-", "private", "quoted data",
            "hidden resume", first.conversationKey, "\u200B")) assertFalse(blocked, blocked in text)
        assertTrue(etaContextBriefValid(text))
    }

    @Test fun invisibleTagsAreRemovedBeforeHandoffRedactionButEmojiStayJoined() {
        val tag = String(Character.toChars(0xE0061))
        val reply = EtaMessage("assistant", "👩‍💻 key-${tag}one")
        val history = listOf(EtaMessage("user", "Go${tag}al"), reply)
        val draft = etaVisibleHandoff(history, labels, listOf(first), "Next${tag} step")
        assertFalse(tag in draft)
        assertTrue("👩‍💻 [redacted]" in draft && "Next step" in draft)
        assertEquals("👩‍💻 [redacted]", etaHandoffAnswer(history, listOf(first)))
        val split = listOf(EtaMessage("assistant", "👩‍💻 key-\u200D\u200Cone"))
        assertEquals("👩‍💻 [redacted]", etaHandoffAnswer(split, listOf(first)))
    }

    @Test fun handoffFromDisplayedMessagesKeepsTheRequestButSkipsAutomaticRecovery() {
        val request = EtaMessage("user", "Review the project")
        val recovery = EtaMessage("user", "Resume interrupted work", recoveryContinuation = true)
        val reply = EtaMessage("assistant", "Reviewed")
        val displayed = etaDisplayHistory(listOf(request, recovery, reply))
        assertTrue(displayed[1].recoveryContinuation)
        assertEquals(etaVisibleHandoff(listOf(request, reply), labels, emptyList()),
            etaVisibleHandoff(displayed, labels, emptyList()))
    }

    @Test fun returnRequiresTheSameConversationProfileWidgetWorkspaceAndDestination() {
        val route = EtaHandoffOrigin("source", api, cli)
        assertTrue(route.matches("source", api, cli))
        assertFalse(route.matches("other", api, cli))
        assertFalse(route.matches("source", api.copy(account = other.conversationKey), cli))
        assertFalse(route.matches("source", api.copy(account = null), cli))
        assertFalse(route.matches("source", api.copy(focus = "other.owl"), cli))
        assertFalse(route.matches("source", api, cli.copy(focus = null)))
        assertFalse(route.matches("source", api.copy(workspace = "/root/b"), cli))
        assertFalse(route.matches("source", api, cli.copy(console = EtaConsoleAgent.Qwen)))
        assertFalse(route.matches("source", api, cli.copy(target = null)))
        assertFalse(route.matches("source", api, cli.copy(account = first.conversationKey)))
        val fromConsole = EtaHandoffOrigin("cli", cli, api)
        assertTrue(fromConsole.matches("cli", cli, api))
        assertFalse(fromConsole.matches("cli", cli, api.copy(account = other.conversationKey)))
    }

    @Test fun sameNamedRecipientsRemainDistinctWithoutDisclosingSecrets() {
        val custom = first.copy(provider = EtaProviderId.CUSTOM, baseUrl = "https://one.example.com/private")
        val alternate = custom.copy(baseUrl = "https://two.example.com/private")
        val all = listOf(first, other, custom, alternate)
        val labels = all.map { etaHandoffRecipient(it, all) }
        assertEquals(4, labels.toSet().size)
        assertTrue("one.example.com" in labels[2])
        assertTrue("two.example.com" in labels[3])
        assertTrue(labels.none { "private" in it || "key-" in it })
    }

    @Test fun noOldAnswerReturnsAfterAnUnansweredRequest() {
        val messages = listOf(EtaMessage("user", "A"), EtaMessage("assistant", "old"), EtaMessage("user", "B"))
        assertNull(etaHandoffAnswer(messages, listOf(first)))
        assertEquals("new [redacted]", etaHandoffAnswer(
            messages + EtaMessage("assistant", "new key-one", providerMessage = "hidden"), listOf(first)))
        assertNull(etaHandoffAnswer(emptyList(), emptyList()))
    }

    @Test fun clearingEitherEndOfAHandoffSeversTheLinkEvenWhenTheSessionIdAndProfileAreReused() {
        class Session(override var origin: EtaHandoffOrigin?) : EtaHandoffSession
        val pool = EtaSessionPool<EtaChatKey, Session>(12, { true }, {})
        val parent = EtaChatKey(api.target, "parent")
        val child = parent.copy(conversationId = "child")
        val otherChild = parent.copy(conversationId = "sibling")
        val otherScope = child.copy(target = null)
        val route = EtaHandoffOrigin(parent.conversationId, api, api)
        val elsewhere = api.copy(target = null, focus = null)
        val anotherRoute = EtaHandoffOrigin(parent.conversationId, elsewhere, elsewhere)
        pool.get(parent) { Session(EtaHandoffOrigin("ancestor", api, api)) }
        pool.get(child) { Session(route) }
        pool.get(otherChild) { Session(route) }
        pool.get(otherScope) { Session(anotherRoute) }
        pool.forgetHandoffs(child)
        assertNull(pool.get(child) { Session(route) }.origin)
        assertEquals(route, pool.peek(otherChild)?.origin)
        assertNotNull(pool.peek(parent)?.origin)
        pool.forgetHandoffs(parent)
        assertNull(pool.get(parent) { Session(route) }.origin)
        assertNull(pool.get(otherChild) { Session(route) }.origin)
        assertEquals(anotherRoute, pool.peek(otherScope)?.origin)
    }

    @Test fun peekingAtTheSourceDoesNotKeepOldConversationsAlive() {
        val pool = EtaSessionPool<String, String>(2, { true }, {})
        pool.get("a") { "first" }
        pool.get("b") { "second" }
        assertEquals("first", pool.peek("a"))
        pool.get("c") { "third" }
        assertNull(pool.peek("a"))
    }
}
