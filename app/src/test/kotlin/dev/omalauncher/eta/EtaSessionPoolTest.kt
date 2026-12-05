package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class EtaSessionPoolTest {
    private data class FakeSession(var busy: Boolean = false)

    @Test
    fun anotherWindowFindsTheSameTaskAndBusyTargetsSurviveIdleEviction() {
        val cleared = mutableListOf<FakeSession>()
        val pool = EtaSessionPool<String?, FakeSession>(2, { !it.busy }, cleared::add)
        val background = pool.get("kwgt:151", ::newSession).apply { busy = true }
        val oldChat = pool.get(null, ::newSession)
        pool.get("clock.owl", ::newSession)

        assertEquals(1, cleared.size)
        assertSame(oldChat, cleared.single())
        assertSame(background, pool.get("kwgt:151", ::newSession))
        assertNotSame(oldChat, pool.get(null, ::newSession))
    }

    @Test
    fun openingAnotherTargetDoesNotClearAnyActiveTaskEvenOverIdleLimit() {
        val cleared = mutableListOf<FakeSession>()
        val pool = EtaSessionPool<String, FakeSession>(1, { !it.busy }, cleared::add)
        val first = pool.get("clock.owl", ::newSession).apply { busy = true }
        val second = pool.get("kwgt:10", ::newSession).apply { busy = true }
        val third = pool.get("kwgt:11", ::newSession)
        assertEquals(0, cleared.size)
        assertSame(first, pool.get("clock.owl", ::newSession))
        assertSame(second, pool.get("kwgt:10", ::newSession))
        assertEquals(1, cleared.size)
        assertSame(third, cleared.single())
    }

    private fun newSession() = FakeSession()
}
