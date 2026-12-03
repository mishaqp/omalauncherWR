package dev.omalauncher.widgets

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.SharedPreferences
import dev.omalauncher.ui.home.canSwapTiles
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

class AndroidWidgetsTest {
    private class Prefs : ContextWrapper(null) {
        private val files = mutableMapOf<String, MutableMap<String, String>>()
        var failPlacement = false
        var failGrid = false

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val file = files.getOrPut(name) { mutableMapOf() }
            return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
                when (method.name) {
                    "getString" -> file[args[0] as String] ?: args[1]
                    "edit" -> {
                        val pending = mutableMapOf<String, String>()
                        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { editor, op, values ->
                            when (op.name) {
                                "putString" -> editor.also { pending[values[0] as String] = values[1] as String }
                                "apply", "commit" -> {
                                    val ok = !(name == "app_widgets" && failPlacement || name == "widget_grid" && failGrid)
                                    if (ok) file.putAll(pending)
                                    ok
                                }
                                else -> error(op.name)
                            }
                        }
                    }
                    else -> error(method.name)
                }
            } as SharedPreferences
        }

        fun savedIds(): List<Int> {
            val data = JSONObject(files.getValue("app_widgets").getValue("items")).getJSONArray("data")
            return (0 until data.length()).map { data.getJSONObject(it).getInt("id") }
        }
    }

    @Test fun releaseOnlyAfterPlacementRemovalSucceeds() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val store = AndroidWidgets(prefs, layout)
        val widget = AndroidWidget(42, 1, ComponentName("example", "example.Clock"), "Clock", 2 to 2, 1 to 1)
        assertTrue(store.add(widget))
        layout.set(widget.key, Cell(1, 2, 2, 2))
        val released = mutableListOf<Int>()
        store.onDelete = {
            assertTrue(prefs.savedIds().isEmpty())
            assertTrue(store.ids.isEmpty())
            assertNull(layout.cell(it.key))
            released += it.id
        }
        prefs.failPlacement = true
        assertFalse(store.remove(widget.key))
        assertTrue(released.isEmpty())
        assertEquals(setOf(42), store.ids)
        assertEquals(listOf(42), prefs.savedIds())
        assertEquals(Cell(1, 2, 2, 2), layout.cell(widget.key))
        prefs.failPlacement = false
        assertTrue(store.remove(widget.key))
        assertFalse(store.remove(widget.key))
        assertEquals(listOf(42), released)
    }

    @Test fun replacementInheritsCellsAndPageOverridesAcrossScreens() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val old = AndroidWidget.keyOf(42)
        val bound = AndroidWidget.keyOf(72)
        layout.set(old, Cell(1, 0, 2, 2), Screen.MAIN)
        layout.set(old, Cell(2, 3, 2, 2), Screen.COVER)
        layout.setPage(old, 4, Screen.COVER)
        layout.set(old, Cell(7, 1, 3, 2), Screen.UNFOLDED)
        layout.setPage(old, 2, Screen.UNFOLDED)
        assertTrue(layout.copyPlacement(old, bound))
        assertEquals(layout.cell(old, Screen.COVER), layout.cell(bound, Screen.COVER))
        layout.remove(old)
        val restored = WidgetLayout(prefs)
        assertEquals(4, restored.page(bound, Screen.COVER))
        assertEquals(Cell(1, 0, 2, 2), restored.cell(bound, Screen.MAIN))
        assertEquals(Cell(2, 3, 2, 2), restored.cell(bound, Screen.COVER))
        assertEquals(2, restored.page(bound, Screen.UNFOLDED))
        assertEquals(Cell(7, 1, 3, 2), restored.cell(bound, Screen.UNFOLDED))
        assertNull(restored.cell(old, Screen.COVER))
    }

    @Test fun failedGridWriteDoesNotMoveTheOriginalPlacementToANewBinding() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val old = AndroidWidget.keyOf(42)
        val bound = AndroidWidget.keyOf(72)
        val cell = Cell(1, 0, 3, 2)
        layout.set(old, cell)
        layout.save()
        prefs.failGrid = true
        assertFalse(layout.copyPlacement(old, bound))
        assertEquals(cell, layout.cell(old))
        assertNull(layout.cell(bound))
        assertEquals(cell, WidgetLayout(prefs).cell(old))
    }

    @Test fun differentSizedSwapsCannotShrinkAnAndroidWidget() {
        val clock = AndroidWidget(42, 1, ComponentName("example", "example.Clock"), "Clock", 3 to 2, 2 to 2)
        val shortcut = Shortcut("app", 1, "App")
        val clockCell = Cell(0, 0, 3, 2)
        val shortcutCell = Cell(3, 0, 1, 1)
        assertFalse(canSwapTiles(clock, clockCell, shortcut, shortcutCell))
        assertFalse(canSwapTiles(shortcut, shortcutCell, clock, clockCell))
        val calendar = clock.copy(id = 43, label = "Calendar")
        assertTrue(canSwapTiles(clock, clockCell, calendar, Cell(3, 0, 3, 2)))
    }

    @Test fun approvalAfterReturningToMainKeepsThePageChosenOnTheCover() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val store = AndroidWidgets(prefs, layout)
        val widget = AndroidWidget(42, 4, ComponentName("example", "example.Clock"), "Clock", 2 to 2, 1 to 1)
        assertEquals(Screen.MAIN, layout.screen)
        assertTrue(store.add(widget, Screen.COVER))
        assertEquals(1, store.onGrid(Screen.MAIN).single().page)
        assertEquals(4, store.onGrid(Screen.COVER).single().page)
        assertEquals(4, WidgetLayout(prefs).page(widget.key, Screen.COVER))
    }

    @Test fun widgetReturningFromPersonalUsesAFreeCellWhenItsOldCellIsOccupied() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val owl = WidgetItem(WidgetSpec(File("notes.owl"), "Notes", 1, 0, null, size = 2 to 2))
        val clock = AndroidWidget(42, 1, ComponentName("example", "example.Clock"), "Clock", 2 to 2, 1 to 1)
        val occupied = Cell(0, 0, 2, 2)
        layout.set(owl.key, occupied)
        layout.set(clock.key, Cell(0, 0, 3, 2))
        assertTrue(layout.place(listOf(owl, clock), cols = 5, rows = 4).isEmpty())
        val restored = WidgetLayout(prefs)
        assertEquals(occupied, restored.cell(owl.key))
        assertEquals(Cell(2, 0, 3, 2), restored.cell(clock.key))
    }

    @Test fun widgetReturningFromPersonalDoesNotDisplaceAFullscreenPage() {
        val layout = WidgetLayout(Prefs())
        val face = WidgetItem(WidgetSpec(File("face.owl"), "Face", 1, 0, null, kind = dev.omalauncher.widgets.lang.OwlKind.Face))
        val clock = AndroidWidget(42, 1, ComponentName("example", "example.Clock"), "Clock", 2 to 2, 1 to 1)
        layout.set(clock.key, Cell(0, 0, 2, 2))
        assertEquals(face, layout.owner(listOf(face, clock)))
        assertEquals(listOf(clock), layout.place(listOf(face, clock), cols = 4, rows = 4))
    }
}
