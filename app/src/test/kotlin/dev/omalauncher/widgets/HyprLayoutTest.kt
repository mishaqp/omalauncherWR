package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HyprLayoutTest {
    private val first = HyprLayout(style = HyprStyle(radius = 17), primary = .65f)
        .swap(HyprWindow.Terminal, HyprWindow.Music).hide(HyprWindow.Files).toggle(HyprWindow.Music)
    private val other = HyprLayout(secondary = .41f).hide(HyprWindow.Terminal)

    @Test fun keepsWindowsWithTheirOwnPageAndLeavesOrdinaryTilesAlone() {
        val face = FacePage("face.owl")
        val grid = TilePage(listOf(WidgetTile("time.owl", Cell(0, 0, 3, 3))))
        val parked = grid.copy(hyprland = first.copy(enabled = false))
        val desktop = TilePage(emptyList(), other)
        val cover = HomeLayout(4, listOf(TilePage(emptyList(), HyprLayout())))
        for (pages in listOf(listOf(face, parked, desktop), listOf(desktop, face, parked))) {
            val main = HomeLayout(6, pages)
            val text = Toml.write(HomeFile.encode(emptyMap(), main, mapOf(Screen.COVER to cover)))
            val decoded = HomeFile.decode(Toml.parse(text), 6)
            assertTrue(decoded.problems.toString(), decoded.problems.isEmpty())
            assertEquals(main, decoded.layout)
            assertEquals(cover, decoded.screens[Screen.COVER])
        }
        assertFalse(Toml.write(HomeFile.encode(emptyMap(), HomeLayout(6, listOf(face, grid)))).contains("hyprland"))
    }

    @Test fun copiedDesktopsHaveIndependentSessions() {
        val page = TilePage(emptyList(), first)
        val home = HomeLayout(6, listOf(page, page))
        val pages = HomeFile.decode(HomeFile.encode(emptyMap(), home), 6).layout.pages
        val copy = (pages.last() as TilePage).hyprland!!
        assertNotEquals(first.id, copy.id)
        assertEquals(first, copy.copy(id = first.id))
    }

    @Test fun sparsePageNumbersSurviveTheGridCache() {
        val scenes = mapOf(1 to first, 5 to other)
        assertEquals(scenes, HyprLayout.restore(HyprLayout.cache(scenes)))
        assertTrue(HyprLayout.restore("").isEmpty())
    }

    @Test fun hiddenWindowsNeverRetainZoomOrFocus() {
        val one = first.hide(HyprWindow.Music)
        assertNull(one.zoom)
        assertEquals(HyprWindow.Terminal, one.focus)
        val empty = one.hide(HyprWindow.Terminal)
        assertTrue(empty.visible.isEmpty())
        assertNull(empty.focus)
        assertEquals(empty, HyprLayout.decode(empty.encode()))
        assertEquals(listOf(HyprWindow.Files), empty.show(HyprWindow.Files).visible)
    }

    @Test fun badSizesAndDuplicateWindowsFallBackToAUsableLayout() {
        val scene = HyprLayout.decode(mapOf("primary" to -2, "secondary" to Double.NaN, "order" to listOf("Music", "Music")))
        assertEquals(HyprLayout(id = scene.id), scene)
    }
}
