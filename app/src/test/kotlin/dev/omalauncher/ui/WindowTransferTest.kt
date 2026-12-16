package dev.omalauncher.ui

import dev.omalauncher.wayland.Client
import dev.omalauncher.wayland.Surface
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.XdgSurface
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.HyprWindow
import org.junit.Assert.*
import org.junit.Test

class WindowTransferTest {
    private val wm = WindowManager { it.run() }
    private val server = WaylandServer("", wm).also { wm.server = it }

    private fun window(): XdgToplevel {
        val client = Client(server, -1)
        val xdg = XdgSurface(client, 3, 3, Surface(client, 2, 4))
        return XdgToplevel(client, 4, 3, xdg).also {
            xdg.toplevel = it
            wm.toplevelCreated(it)
        }
    }

    @Test fun movingBetweenDesksRetiresTheOldTileAndPreservesTheClient() {
        val app = window()
        assertTrue(wm.embed(app, "desk", HyprWindow.Files))
        val first = checkNotNull(wm.tile)
        assertEquals(HyprWindow.Files, first.kind)
        assertFalse(wm.transfer(first, "", HyprWindow.Terminal))
        assertFalse(wm.transfer(first, "desk", HyprWindow.Terminal))
        assertTrue(first.valid)
        assertTrue(wm.transfer(first, "next", HyprWindow.Terminal))
        assertFalse(first.valid)
        assertFalse(wm.restore(first))
        assertFalse(wm.transfer(first, "third", HyprWindow.Music))
        val current = checkNotNull(wm.tile)
        assertEquals("next", current.pageId)
        assertEquals(HyprWindow.Terminal, current.kind)
        assertNull(wm.handleOf(app))
        assertSame(app, current.window)
        wm.openAppWindow = { error("launch denied") }
        assertFalse(wm.restore(current))
        val retry = checkNotNull(wm.tile)
        assertEquals("next", retry.pageId)
        assertEquals(HyprWindow.Terminal, retry.kind)
        wm.openAppWindow = {}
        assertTrue(wm.restore(retry))
        assertNotNull(wm.handleOf(app))
        assertNull(wm.tile)
        assertEquals(listOf(app), wm.appWindows.toList())
    }

    @Test fun delayedActivityAndTileCallbacksCannotCloseTheNewTask() {
        val app = window()
        val handle = checkNotNull(wm.handleOf(app))
        val first = checkNotNull(wm.claimActivity(handle) { fail("configuration change closed the task") })
        var finishes = 0
        val current = checkNotNull(wm.claimActivity(handle) { finishes++ })
        assertFalse(first.valid)
        assertTrue(wm.embed(app, "stable-id"))
        val tile = checkNotNull(wm.tile)
        assertFalse(current.valid)
        assertEquals(1, finishes)
        assertSame(app, tile.window)
        assertNull(wm.handleOf(app))
        assertTrue(wm.restore(tile))
        val next = checkNotNull(wm.handleOf(app))
        assertNotEquals(handle, next)
        assertNull(wm.claimActivity(handle) {})
        val returned = checkNotNull(wm.claimActivity(next) {})
        wm.destroyActivity(first, true)
        wm.destroyActivity(current, true)
        assertFalse(wm.restore(tile))
        assertTrue(returned.valid)
        assertSame(app, returned.window)
        assertEquals(listOf(app), wm.appWindows.toList())
        assertNull(wm.tile)
    }

    @Test fun launchFailureLeavesExactlyOneRetryableOwnerAndNoStaleHandle() {
        val app = window()
        assertTrue(wm.embed(app, "desk"))
        val stale = checkNotNull(wm.tile)
        var rejected = ""
        wm.openAppWindow = { rejected = it; error("launch denied") }
        assertFalse(wm.restore(stale))
        assertFalse(stale.valid)
        assertNull(wm.windowByHandle(rejected))
        val retry = checkNotNull(wm.tile)
        assertSame(app, retry.window)
        assertEquals("desk", retry.pageId)
        assertFalse(wm.restore(stale))
        wm.openAppWindow = {}
        assertTrue(wm.restore(retry))
        assertNotEquals(rejected, wm.handleOf(app))
    }

    @Test fun aTerminalClaimAndAnotherClientCannotStealTheSlot() {
        val app = window()
        val other = window()
        wm.claim = { true }
        val reserved = window()
        assertFalse(wm.embed(reserved, "desk"))
        assertTrue(wm.embed(app, "desk"))
        assertFalse(wm.embed(other, "another"))
        wm.toplevelDestroyed(reserved)
        assertSame(app, wm.tile?.window)
        wm.toplevelDestroyed(app)
        assertNull(wm.tile)
        assertTrue(wm.embed(other, "another"))
        wm.toplevelDestroyed(app)
        assertSame(other, wm.tile?.window)
    }

    @Test fun aLostRecentsCardGetsANewHandleOnlyAfterLaunchSucceeds() {
        val app = window()
        val handle = checkNotNull(wm.handleOf(app))
        val owner = checkNotNull(wm.claimActivity(handle) {})
        wm.openAppWindow = { error("launch denied") }
        wm.reopen(handle)
        assertTrue(owner.valid)
        assertEquals(handle, wm.handleOf(app))
        wm.openAppWindow = {}
        wm.reopen(handle)
        assertFalse(owner.valid)
        assertNull(wm.windowByHandle(handle))
        assertNotNull(wm.handleOf(app))
        assertEquals(1, wm.appWindows.size)
    }
}
