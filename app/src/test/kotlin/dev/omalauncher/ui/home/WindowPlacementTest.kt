package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileClose
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileSpec
import org.junit.Assert.*
import org.junit.Test

class WindowPlacementTest {
    private val scene = HyprLayout.empty().add(TileSpec(TileContent.Terminal))!!
        .add(TileSpec(TileContent.Terminal, close = TileClose.Remove))!!

    @Test fun closePolicyBelongsToTheInstanceAndSurvivesReordering() {
        val (first, second) = scene.order
        val hidden = scene.swap(first, second).closeTile(first)
        assertTrue(first in hidden.hidden)
        assertEquals(listOf(second), hidden.visible)
        val removed = hidden.closeTile(second)
        assertEquals(listOf(first), removed.order)
        assertNull(removed.focus)
        assertEquals(scene.sessionKey(first), removed.show(first).sessionKey(first))
    }

    @Test fun edgeDropUsesAdjacentEnabledDesktopAndRejectsFullTargets() {
        val first = HyprLayout.empty()
        val second = HyprLayout.empty()
        val desks = mapOf(6 to second, 3 to first.copy(enabled = false), 1 to first, 4 to scene)
        assertEquals(1, adjacentDesktop(desks, scene.id, -1)?.first)
        assertEquals(6, adjacentDesktop(desks, scene.id, 1)?.first)
        assertNull(adjacentDesktop(desks, first.id, -1))
        assertNull(adjacentDesktop(desks, scene.id, 0))
        val full = second.copy(order = HyprWindow.entries)
        assertNull(adjacentDesktop(desks + (6 to full), scene.id, 1))
    }

    @Test fun floatingWindowsKeepTheirStateOnZoomAndClose() {
        val slot = scene.focus!!
        val floating = scene.toggleFloating(slot)
        assertNotNull(floating.spec(slot).floating)
        assertEquals(floating, floating.toggle(slot).toggle(slot))
        assertEquals(scene, floating.toggleFloating(slot))
        assertEquals(scene.sessionKey(slot), floating.sessionKey(slot))
    }

    @Test fun replacementAndMovesRememberTheLaunchTargetOnlyForDedicatedAndroidTiles() {
        val app = scene.add(TileSpec(TileContent.Android, "a/.Main"))!!.add(TileSpec(TileContent.Android, "b/.Main"))!!
        val (left, right) = app.order.takeLast(2)
        val changed = app.withAndroidApp(left, "c/.Main")
        assertEquals(app.spec(left).copy(value = "c/.Main"), changed.spec(left))
        val moved = changed.movedAndroid(left, right, "c/.Chat", "b/.Details")
        assertEquals("b/.Main", moved.spec(left).value)
        assertEquals("c/.Main", moved.spec(right).value)
        assertEquals(moved, HyprLayout.decode(moved.encode()))
        val normal = scene.order.first()
        assertEquals(app, app.withAndroidApp(normal, "c/.Main"))
        assertEquals("a/.Main", app.movedAndroid(left, normal, "a/.Main", null).spec(left).value)
        assertEquals("d/.Main", app.movedAndroid(normal, right, "d/.Main", null).spec(right).value)
    }
}
