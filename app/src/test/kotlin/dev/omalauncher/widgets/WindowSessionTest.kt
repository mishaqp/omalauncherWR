package dev.omalauncher.widgets

import org.junit.Assert.*
import org.junit.Test

class WindowSessionTest {
    @Test fun hiddenAndDisabledDesksRetainLocalFilesAndTerminalsButNotTheSameGuestOnRemoval() {
        val scene = HyprLayout.empty().add(TileSpec(TileContent.Terminal))!!.add(TileSpec(TileContent.Files))!!
        val terminal = scene.order.first()
        val files = scene.order.last()
        val hidden = scene.hide(terminal).hide(files)
        assertTrue(hidden.acceptsGuest(scene, terminal))
        assertFalse(hidden.copy(enabled = false).acceptsGuest(scene, terminal))
        assertTrue(listOf(hidden.copy(enabled = false)).keepsSession(scene.sessionKey(files), TileContent.Files))
        val next = hidden.remove(terminal).add(TileSpec(TileContent.Terminal))!!
        assertFalse(next.acceptsGuest(scene, terminal))
        assertTrue(next.acceptsGuest(scene, files))
        assertFalse(listOf(next).keepsSession(scene.sessionKey(terminal), TileContent.Terminal))
        assertTrue(listOf(next).keepsSession(scene.sessionKey(files), TileContent.Files))
    }

    @Test fun transferPreservesItsSessionAndCannotClaimTheWrongLegacyWindow() {
        val before = HyprLayout("old")
        val target = HyprLayout("new")
        val (left, right) = before.transfer(HyprWindow.Terminal, target)!!
        assertFalse(left.acceptsGuest(before, HyprWindow.Terminal))
        assertTrue(right.acceptsGuest(target, right.focus!!))
        assertTrue(listOf(left, right).keepsSession("old", TileContent.Terminal))
        assertFalse(listOf(left).keepsSession("old", TileContent.Terminal))
        assertTrue(listOf(left).keepsSession("old", TileContent.Files))
        assertTrue(listOf(left, right).keepsSession("new", TileContent.Terminal))
        assertTrue(listOf(left, right).keepsSession("new", TileContent.Files))
        assertFalse(right.acceptsGuest(before, HyprWindow.Files))
    }

    @Test fun activeOwlVisibilityHonorsHideZoomAndDesktopType() {
        val scene = HyprLayout.empty().add(TileSpec(TileContent.Owl, "clock.owl"))!!.add(TileSpec(TileContent.Files))!!
        assertTrue(scene.showsOwl("clock.owl"))
        assertFalse(scene.showsOwl("clock-old.owl"))
        assertFalse(scene.toggle(scene.order.last()).showsOwl("clock.owl"))
        assertFalse(scene.hide(scene.order.first()).showsOwl("clock.owl"))
        assertFalse(scene.copy(enabled = false).showsOwl("clock.owl"))
        assertTrue(scene.toggle(scene.order.first()).showsOwl("clock.owl"))
    }
}
