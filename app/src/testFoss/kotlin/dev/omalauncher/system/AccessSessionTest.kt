package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessSessionTest {
    @Test fun saverConfirmationsCannotCrossRootSessions() {
        val session = AccessSession()
        val first = requireNotNull(session.start(Provider.ROOT, false))
        assertNull(session.rootTicket)
        assertTrue(session.finish(first, AccessState.GRANTED))
        assertEquals(first, session.rootTicket)
        session.disconnect()
        assertNull(session.rootTicket)
        val other = requireNotNull(session.start(Provider.SHIZUKU, false))
        assertTrue(session.finish(other, AccessState.GRANTED))
        assertNull(session.rootTicket)
        session.disconnect()
        val next = requireNotNull(session.start(Provider.ROOT, false))
        assertTrue(session.finish(next, AccessState.GRANTED))
        assertEquals(next, session.rootTicket)
        assertFalse(first == session.rootTicket)
    }

    @Test fun noSilentAccessOrFallback() {
        val session = AccessSession()
        for (provider in Provider.entries) {
            assertNull(session.start(provider, disabled = true))
            val ticket = requireNotNull(session.start(provider, disabled = false))
            assertNull(session.selected)
            for (other in Provider.entries) assertNull(session.start(other, disabled = false))
            assertTrue(session.finish(ticket, AccessState.DENIED))
            assertFalse(session.finish(ticket, AccessState.GRANTED))
            assertNull(session.selected)
            assertNull(session.pending)
        }
    }

    @Test fun latePermissionResultsDoNotReopenDisconnectedSessions() {
        val session = AccessSession()
        val old = requireNotNull(session.start(Provider.ROOT, false))
        assertEquals(Provider.ROOT, session.disconnect())
        val current = requireNotNull(session.start(Provider.SHIZUKU, false))
        assertFalse(session.finish(old, AccessState.GRANTED))
        assertNull(session.selected)
        assertTrue(session.finish(current, AccessState.GRANTED))
        assertEquals(Provider.SHIZUKU, session.selected)
        assertNull(session.start(Provider.ROOT, false))
        assertEquals(Provider.SHIZUKU, session.disconnect())
        assertNull(session.selected)
        assertNull(AccessSession().selected)
    }
}
