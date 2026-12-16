package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprPresets
import dev.omalauncher.widgets.HyprTheme
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileMode
import org.junit.Assert.*
import org.junit.Test

class HyprEditTest {
    private val page = HyprLayout("main")
    private val initial = HyprDraft(page, HyprPresets())

    @Test fun oneUndoPerDragAndNoWriteOnDiscard() {
        val edit = HyprEdit(initial)
        edit.drag(true)
        for (size in 1..16) edit.style(page.style.copy(padding = size))
        edit.drag(false)
        edit.change(edit.draft.store("Soft", false))
        edit.undo()
        assertEquals(16, edit.draft.scene.style.padding)
        assertTrue(edit.draft.presets.styles.isEmpty())
        edit.undo()
        assertEquals(initial, edit.draft)
        assertFalse(edit.canUndo)
        assertEquals(0, page.style.padding)
    }

    @Test fun applyAcrossPagesKeepsOtherStateIndependent() {
        val layout = page.copy(mode = TileMode.Dwindle, secondary = .3f).hide(HyprWindow.Music)
        val style = HyprTheme.Tokyo.apply(page.style).copy(inactiveOpacity = 39)
        val saved = initial.copy(scene = layout.copy(style = style)).store("  Ночь  ", false).store("Ночь", true)
        val other = HyprLayout("second")
        val restored = HyprDraft.restore(saved.save()).copy(scene = other)
        val arranged = restored.load("Ночь", true)
        assertEquals(layout.copy(id = "second"), arranged.scene)
        val themed = restored.load("Ночь", false)
        assertEquals(other.copy(style = style), themed.scene)
        assertEquals(saved.scene.copy(id = "second"), arranged.load("Ночь", false).scene)
        assertEquals(saved.scene.copy(id = "second"), themed.load("Ночь", true).scene)
    }

    @Test fun removingAndReplacingCanBeUndone() {
        val edit = HyprEdit(initial.store("i", true))
        val original = edit.draft.presets
        edit.layout(page.copy(mode = TileMode.Grid))
        edit.change(edit.draft.store("i", true))
        assertEquals(TileMode.Grid, edit.draft.presets.layouts.getValue("i").mode)
        edit.change(edit.draft.remove("i", true))
        assertTrue(edit.draft.presets.layouts.isEmpty())
        edit.undo()
        assertEquals(TileMode.Grid, edit.draft.presets.layouts.getValue("i").mode)
        edit.undo()
        assertEquals(original, edit.draft.presets)
        assertSame(initial, initial.store(" ", false))
        assertSame(initial, initial.load("missing", true))
    }
}
