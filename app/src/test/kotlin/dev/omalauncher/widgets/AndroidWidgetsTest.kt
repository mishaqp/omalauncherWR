package dev.omalauncher.widgets

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.ui.unit.IntRect
import dev.omalauncher.ui.home.canSwapTiles
import dev.omalauncher.ui.home.acceptsHomeDrop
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

        fun savedWidgets() = JSONObject(files.getValue("app_widgets").getValue("items")).getJSONArray("data").let { data ->
            (0 until data.length()).map(data::getJSONObject)
        }

        fun savedIds() = savedWidgets().map { it.getInt("id") }
    }

    @Test fun movingALayerUsesTheSpaceOtherFramesWillActuallyOccupyWithoutIt() {
        val layout = WidgetLayout(Prefs())
        val provider = ComponentName("org.kustom.widget", "org.kustom.widget.Widget")
        val moving = AndroidWidget(42, 0, provider, "Moving", 2 to 1, 1 to 1, faceLayer = true)
        val staying = moving.copy(id = 43, label = "Staying")
        val metrics = HomeGridMetrics(Screen.MAIN, 5, 1, Triple(20f, 40f, 0), false, FaceViewport(0, 0, 100, 40, 1f))
        val prospective = IntRect(60, 0, 100, 40)
        layout.setFaceFrame(staying.key, requireNotNull(FaceFrame.parse(listOf("40dp", "40dp", "right-40dp", "0dp"))))
        layout.setFaceFrame(moving.key, requireNotNull(FaceFrame.parse(listOf("40dp", "40dp", "0dp", "0dp"))))

        val items = listOf(moving, staying)
        assertTrue(layout.faceFrameObstacles(items, metrics).any(prospective::intersectsFrame))
        assertEquals(listOf(IntRect(20, 0, 60, 40)), layout.faceFrameObstacles(items, metrics, except = moving.key))

        layout.set(moving.key, Cell(0, 0, 2, 1))
        assertTrue(layout.faceFrameObstacles(items, metrics).any(prospective::intersectsFrame))
        assertEquals(listOf(IntRect(20, 0, 60, 40)), layout.faceFrameObstacles(items, metrics, except = moving.key))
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

    @Test fun persistsAnUpdatedLabelWithoutChangingGridPlacement() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val store = AndroidWidgets(prefs, layout)
        val widget = AndroidWidget(42, 4, ComponentName("org.kustom.widget", "Widget"), "Morning", 2 to 2, 1 to 1)
        assertTrue(store.add(widget))
        val cell = Cell(1, 2, 3, 2)
        layout.set(widget.key, cell)
        val before = prefs.savedWidgets().single()
        prefs.failPlacement = true
        assertFalse(store.rename(widget.id, "Evening"))
        assertEquals("Morning", store.items.single().label)
        assertEquals("Morning", prefs.savedWidgets().single().getString("label"))
        prefs.failPlacement = false
        assertTrue(store.rename(widget.id, "Evening"))
        assertEquals("Evening", store.items.single().label)
        assertEquals(before.put("label", "Evening").toString(), prefs.savedWidgets().single().toString())
        assertEquals(cell, layout.cell(widget.key))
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

    @Test fun freeFramesPersistAndCanMoveBackToTheGridOnOneScreenOnly() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val old = AndroidWidget.keyOf(42)
        val replacement = AndroidWidget.keyOf(72)
        val frame = requireNotNull(FaceFrame.parse(listOf("80%", "88dp", "center", "bottom-16dp")))
        val cover = Cell(1, 0, 3, 2)
        layout.set(old, cover, Screen.COVER)
        layout.set(old, Cell(0, 1, 2, 2), Screen.MAIN)
        layout.setFaceFrame(old, frame, Screen.MAIN)
        layout.save()
        assertEquals(frame, WidgetLayout(prefs).faceFrame(old, Screen.MAIN))
        assertNull(WidgetLayout(prefs).cell(old, Screen.MAIN))
        assertTrue(layout.copyPlacement(old, replacement))
        assertEquals(frame, WidgetLayout(prefs).faceFrame(replacement, Screen.MAIN))
        assertEquals(cover, WidgetLayout(prefs).cell(replacement, Screen.COVER))
        layout.set(replacement, Cell(3, 4, 1, 2), Screen.MAIN)
        layout.save()
        assertNull(WidgetLayout(prefs).faceFrame(replacement, Screen.MAIN))
        assertEquals(cover, WidgetLayout(prefs).cell(replacement, Screen.COVER))
        assertEquals(frame, WidgetLayout(prefs).faceFrame(old, Screen.MAIN))
    }

    @Test fun automaticallyMovingAFreeWidgetToTheGridDoesNotKeepTwoPlacements() {
        val layout = WidgetLayout(Prefs())
        val widget = AndroidWidget(42, 1, ComponentName("org.kustom.widget", "Widget"), "Player", 2 to 1, 1 to 1, faceLayer = true)
        val frame = requireNotNull(FaceFrame.parse(listOf("80%", "88dp", "center", "bottom-16dp")))
        layout.setFaceFrame(widget.key, frame)
        assertTrue(layout.place(listOf(widget), cols = 4, rows = 8).isEmpty())
        assertNull(layout.faceFrame(widget.key))
        assertEquals(Cell(0, 0, 2, 1), layout.cell(widget.key))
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

    @Test fun explicitKwgtLayerStaysOnTheFaceWithoutLettingOtherTilesReplaceTheFace() {
        val layout = WidgetLayout(Prefs())
        val face = WidgetItem(WidgetSpec(File("panel.owl"), "Face", 0, 0, null, kind = dev.omalauncher.widgets.lang.OwlKind.Face))
        val layer = AndroidWidget(42, 0, ComponentName("org.kustom.widget", "Widget"), "Clock", 2 to 2, 1 to 1, faceLayer = true)
        val other = layer.copy(id = 43, faceLayer = false)
        layout.set(face.key, Cell(0, 0, 6, 8))
        layout.set(layer.key, Cell(2, 3, 2, 2))
        assertEquals(face, layout.owner(listOf(face, layer, other)))
        assertEquals(listOf(other), layout.place(listOf(face, layer, other), cols = 6, rows = 8))
        assertEquals(Cell(2, 3, 2, 2), layout.cell(layer.key))
        assertFalse(layout.claim(other, listOf(face, layer)))
        assertTrue(layout.claim(layer.copy(id = 44), listOf(face, layer)))
        assertEquals(Cell(0, 0, 2, 2), layout.cell(AndroidWidget.keyOf(44)))
        assertTrue(acceptsHomeDrop(layer, 0, face))
        assertTrue(acceptsHomeDrop(layer, 2, face))
        assertFalse(acceptsHomeDrop(other, 2, face))
        assertFalse(acceptsHomeDrop(layer, -1, null))
    }

    @Test fun aLayerUsesIndependentScreenPagesWithoutBleedingOntoAnUnrelatedFace() {
        val layout = WidgetLayout(Prefs())
        val store = AndroidWidgets(Prefs(), layout)
        val widget = AndroidWidget(42, -2, ComponentName("org.kustom.widget", "Widget"), "Clock", 2 to 2, 1 to 1,
            faceLayer = true, hiddenLayerScreens = setOf(Screen.UNFOLDED))
        assertTrue(store.add(widget, Screen.MAIN, otherPages = mapOf(Screen.COVER to 3)))
        assertEquals(-2, store.onGrid(Screen.MAIN).single().page)
        assertEquals(3, store.onGrid(Screen.COVER).single().page)
        assertTrue(store.onGrid(Screen.UNFOLDED).isEmpty())
        store.move(widget.key, 4, Screen.UNFOLDED)
        assertEquals(4, store.onGrid(Screen.UNFOLDED).single().page)
    }
}
