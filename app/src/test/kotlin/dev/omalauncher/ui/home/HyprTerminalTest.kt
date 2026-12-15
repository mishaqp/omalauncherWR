package dev.omalauncher.ui.home

import dev.omalauncher.HostNative
import dev.omalauncher.terminal.TerminalSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class HyprTerminalTest {
    private val released = ArrayList<TerminalSession>()
    private val sessions = HyprPtys { released.add(it) }
    private var launches = 0

    private fun open(id: String, allowed: Boolean = true) = sessions.open(id, allowed) {
        launches++
        TerminalSession(listOf("/bin/cat"), listOf("PATH=/usr/bin:/bin", "TERM=xterm-256color"), "/", 44, 13)
    }

    @After fun close() = sessions.closeAll()

    @Test fun noSessionOnPreloadOrWhileStopped() {
        assertNull(open("first", false))
        assertEquals(0, launches)
        val first = checkNotNull(open("first"))
        assertNull(open("first", false))
        assertSame(first, sessions["first"])
        assertEquals(1, launches)
    }

    @Test fun liveInputSurvivesResizeAndRapidSwitches() {
        val first = checkNotNull(open("first"))
        assertTrue(first.type("retained"))
        val deadline = System.nanoTime() + 5_000_000_000L
        while ("retained" !in first.vt.text() && System.nanoTime() < deadline) Thread.sleep(5)
        val second = checkNotNull(open("second"))
        repeat(30) {
            first.resize(34 + it, 12 + it % 8)
            assertSame(second, open("second"))
            assertSame(first, open("first"))
        }
        assertEquals(2, launches)
        assertTrue(first.vt.text().contains("retained"))
        assertFalse(second.vt.text().contains("retained"))
        assertTrue(released.isEmpty())
    }

    @Test fun aLateExitCannotCloseTheNewSessionWithTheSameDeskId() {
        val first = checkNotNull(open("first"))
        sessions.end("first")
        assertNull(sessions["first"])
        val next = checkNotNull(open("first"))
        sessions.end("first", first)
        assertSame(next, sessions["first"])
        assertEquals(listOf(first), released)
        sessions.closeAll()
        sessions.closeAll()
        assertEquals(listOf(first, next), released)
        assertNull(sessions["first"])
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun build() {
            HostNative.load("pty.c")
            HostNative.load("vt.c", extra = HostNative.ghosttyVt())
        }
    }
}
