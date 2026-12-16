package dev.omalauncher.widgets

import org.junit.Assert.*
import org.junit.Test

class HyprOwlTest {
    private val app = TileSpec(TileContent.OwlApp, "chat.owl")
    private val widget = TileSpec(TileContent.Owl, "clock.owl")
    private val scene = HyprLayout.empty().add(app)!!.add(widget)!!

    @Test fun appsAndWidgetsShareTheirDesktopWithoutTakingEachOthersInstances() {
        assertTrue(scene.showsOwl("chat.owl"))
        assertEquals(app, scene.owlTile(app.value, TileContent.OwlApp))
        assertEquals(widget, scene.owlTile(widget.value, TileContent.Owl))
        assertNull(scene.owlTile(app.value, TileContent.Owl))
        assertNull(scene.owlTile(widget.value, TileContent.OwlApp))
        assertNull(scene.owlTile("missing.owl", TileContent.OwlApp))
    }

    @Test fun hidingZoomingDisablingAndReplacingStopOnlyDisplacedOwners() {
        val first = scene.order.first()
        val second = scene.order.last()
        assertNull(scene.hide(first).owlTile(app.value))
        assertEquals(widget, scene.hide(first).owlTile(widget.value))
        assertNull(scene.toggle(second).owlTile(app.value))
        assertNull(scene.copy(enabled = false).owlTile(widget.value))
        assertNull(scene.owlTile(app.value) { it == first })
        assertEquals(widget, scene.owlTile(widget.value) { it == first })
    }

    @Test fun transferReusesTheSameInstanceAndDuplicateImportsGetOnlyOneOwner() {
        val (left, right) = scene.transfer(scene.order.first(), HyprLayout.empty())!!
        assertNull(left.owlTile(app.value))
        assertEquals(app.uid, right.owlTile(app.value)?.uid)
        val duplicate = scene.add(app)!!
        val next = duplicate.spec(duplicate.order.last())
        assertNotEquals(app.uid, next.uid)
        assertEquals(app, duplicate.owlTile(app.value))
        assertEquals(next, duplicate.hide(duplicate.order.first()).owlTile(app.value))
    }
}
