package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HyprShortcutsTest {
    private val page = HyprLayout.empty()

    @Test fun fillsWallpaperWithoutOverlappingOrReplacingExistingIcons() {
        val full = (1..24).fold(page) { scene, n -> scene.addIcon("app$n/.Main") }
        assertEquals(24, full.icons.size)
        assertEquals(24, full.icons.map { it.x to it.y }.toSet().size)
        assertTrue(full.icons.all { it.x in 0f..1f && it.y in 0f..1f })
        assertSame(full, full.addIcon("another/.Main"))
        assertSame(full, full.addIcon("app1/.Main"))
        val moved = full.addIcon("app1/.Main", -5f, 2f)
        assertEquals(0f, moved.icons.first().x)
        assertEquals(1f, moved.icons.first().y)
        assertEquals(24, moved.icons.size)
    }

    @Test fun movesSwapOccupiedCoordinatesAndNewDropsNeverEraseTheTarget() {
        val a = page.addIcon("a/A", .23f, .8f)
        val b = a.addIcon("b/B", .7f, .3f)
        val moved = b.addIcon("b/B", .23f, .8f)
        assertEquals("a/A", moved.icons[0].component)
        assertEquals(.7f, moved.icons[0].x)
        assertEquals(.3f, moved.icons[0].y)
        assertEquals(.23f, moved.icons[1].x)
        assertEquals(.8f, moved.icons[1].y)
        val expanded = moved.addIcon("c/C", .23f, .8f)
        assertEquals(3, expanded.icons.size)
        assertEquals(moved.icons, expanded.icons.take(2))
        assertEquals(3, expanded.icons.map { it.x to it.y }.toSet().size)
        assertSame(expanded, expanded.addIcon("  "))
    }

    @Test fun dockIsIndependentAndRemembersOrderWhenDisabled() {
        val wallpaper = page.addIcon("a/A")
        val dock = wallpaper.copy(dock = true).pinDock("a/A").pinDock("b/B").pinDock("c/C")
        val moved = dock.moveDock("a/A", 2)
        assertEquals(listOf("b/B", "c/C", "a/A"), moved.dockApps)
        assertEquals(wallpaper.icons, moved.icons)
        val restored = HyprLayout.restore(HyprLayout.cache(mapOf(3 to moved.copy(dock = false)))).getValue(3)
        assertEquals(moved, restored.copy(dock = true))
        assertSame(moved, moved.pinDock("a/A"))
        assertSame(moved, moved.moveDock("missing", 2))
        assertSame(moved, moved.moveDock("a/A", 999))
        val full = moved.pinDock("d/D").pinDock("e/E").pinDock("f/F")
        assertSame(full, full.pinDock("g/G"))
        assertEquals(6, full.dockApps.size)
    }
}
