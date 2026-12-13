package dev.omalauncher.ui.home

import org.junit.Assert.*
import org.junit.Test

class DockLayoutTest {
    private val app = "a:pkg/.Main"
    private val work = "$app@12"
    private val layout = DockLayout().add(app).addFolder("  Работа  ", work).addToFolder(1, "l:mail").add("o:news.owl")

    @Test fun onlyAnEnabledAndPopulatedDockIsActive() {
        assertFalse(DockLayout(enabled = true).active)
        assertFalse(layout.active)
        assertTrue(layout.copy(enabled = true).active)
        assertFalse(layout.items.first().folder)
        assertTrue(layout.items[1].folder)
        assertEquals("Работа", layout.items[1].title)
        assertTrue(app in layout)
        assertTrue(work in layout)
    }

    @Test fun duplicatesAreRejectedAcrossFoldersAndSingleApps() {
        assertSame(layout, layout.add(work))
        assertSame(layout, layout.addFolder("Входящие", "l:mail"))
        assertSame(layout, layout.addToFolder(1, app))
        assertSame(layout, layout.addToFolder(1, work))
        val next = layout.addFolder("Чаты", "s:app#chat")
        assertSame(next, next.addToFolder(3, work))
        assertSame(next, next.addToFolder(1, "s:app#chat"))
        assertEquals(3, layout.items.size)
    }

    @Test fun rearrangingEitherLevelLeavesTheOriginalIntact() {
        val changed = layout.moveInFolder(1, 0, 1).rename(1, "  Почта ").move(1, 0)
        assertEquals(DockItem("Почта", listOf("l:mail", work)), changed.items.first())
        assertEquals(DockItem("Работа", listOf(work, "l:mail")), layout.items[1])
        assertEquals(layout.items, changed.move(0, 1).rename(1, "Работа").moveInFolder(1, 1, 0).items)
        assertEquals(layout, layout.move(0, 2).move(2, 0))
    }

    @Test fun lastRemovalDropsTheFolderAndFreesItsKey() {
        val one = layout.removeFromFolder(1, 0)
        assertEquals(DockItem("Работа", listOf("l:mail")), one.items[1])
        assertTrue(work !in one)
        assertEquals(work, one.add(work).items.last().keys.single())
        assertEquals(layout.remove(1), one.removeFromFolder(1, 0))
        assertTrue(work in layout)
    }

    @Test fun invalidInputAndStaleIndicesAreNoOps() {
        for (invalid in listOf("", " ", "bad", "l:", "a: ", "x:foo", "l:" + "x".repeat(2047))) {
            assertSame(layout, layout.add(invalid))
            assertSame(layout, layout.addToFolder(1, invalid))
        }
        for (invalid in listOf("", "  ", "a\nb", "x".repeat(MAX_DOCK_TITLE + 1))) {
            assertSame(layout, layout.addFolder(invalid, "l:test"))
            assertSame(layout, layout.rename(1, invalid))
        }
        assertSame(layout, layout.rename(0, "Home"))
        assertSame(layout, layout.addToFolder(0, "l:test"))
        assertSame(layout, layout.remove(-1))
        assertSame(layout, layout.move(0, 3))
        assertSame(layout, layout.removeFromFolder(1, 2))
        assertSame(layout, layout.moveInFolder(1, -1, 0))
        assertSame(layout, layout.moveInFolder(9, 0, 1))
    }

    @Test fun aFullDockCanStillTakeAppsInExistingFolders() {
        var full = DockLayout().addFolder("Apps", "l:0")
        for (i in 1 until MAX_DOCK_ITEMS) full = full.add("o:$i.owl")
        assertEquals(8, full.items.size)
        assertSame(full, full.add("l:extra"))
        assertSame(full, full.addFolder("More", "l:extra"))
        for (i in 1 until MAX_FOLDER_APPS) full = full.addToFolder(0, "l:$i")
        assertEquals(48, full.items[0].keys.size)
        assertSame(full, full.addToFolder(0, "l:extra"))
    }
}
