package dev.omalauncher.ui.home

import dev.omalauncher.widgets.Screen
import org.junit.Assert.*
import org.junit.Test

class StudioLayoutTest {
    private val phone = StudioArea(1220, 2480, 3f)
    private val first = StudioPin("a:pkg/.Main", .3f, .4f)
    private val second = StudioPin("a:pkg/.Main@22", .7f, .7f)

    @Test fun targetFollowsFaceAndScreenInsteadOfPageNumber() {
        val face = StudioTarget(Screen.MAIN, "toji.owl")
        assertNotEquals(face, face.copy(screen = Screen.COVER))
        assertNotEquals(face, face.copy(file = "another.owl"))
    }

    @Test fun freeMovementAndGridRespectTheVisibleArea() {
        assertEquals(first, phone.position(first, first.x, first.y, false))
        val moved = phone.position(first, -10f, 4f, false)
        assertEquals(84f, moved.x * phone.width, .001f)
        assertEquals(2480f - 84, moved.y * phone.height, .001f)
        val snapped = phone.position(first, first.x, first.y, true)
        assertNotEquals(first, snapped)
        assertEquals(snapped, phone.position(snapped, snapped.x, snapped.y, true))
        val small = StudioArea(0, 4, 3f)
        assertEquals(first.copy(x = .5f, y = .5f), small.position(first, 1f, 0f, true))
    }

    @Test fun pinSlotsStayReachableAfterRotationWithoutChangingStoredCoordinates() {
        val original = List(12) { first.copy(key = "l:app$it", y = .08f + .076f * it) }
        val rotated = StudioArea(2480, 1220, 3f)
        val placed = rotated.arrange(original)
        assertEquals(original.map { it.key }, placed.map { it.key })
        for (i in placed.indices) assertTrue(rotated.free(placed[i], placed.take(i)))
        assertEquals(original, phone.arrange(original))
        assertEquals(placed, rotated.arrange(original))
    }

    @Test fun slotSearchAndDockRespectLimitsAndOrder() {
        val one = StudioArea(56, 56, 1f)
        assertNull(one.add("o:other.owl", listOf(first)))
        assertNull(phone.add(first.key, listOf(first)))
        assertNull(phone.add("l:over", List(MAX_STUDIO_PINS) { first.copy(key = "l:$it") }))
        val next = phone.add("o:clock.owl", listOf(first, second))!!
        assertTrue(phone.free(next, listOf(first, second)))
        val ordered = phone.dock(listOf(second, first, next))
        assertEquals(listOf(first.key, next.key, second.key), ordered.map { it.key })
        assertEquals(1, ordered.map { it.y }.distinct().size)
        assertTrue(ordered.first().y > .9f)
        assertTrue(ordered.zipWithNext().all { (a,b) -> (b.x - a.x) * phone.width >= 167.99f })
        assertEquals(listOf(first, second), one.dock(listOf(first, second)))
    }

    @Test fun narrowWindowLimitsVisibleSlotsWithoutModifyingSavedPins() {
        val small = StudioArea(280, 280, 1f)
        val pins = List(MAX_STUDIO_PINS) { first.copy(key = "l:app$it") }
        val visible = small.arrange(pins)
        assertEquals(25, visible.size)
        for (i in visible.indices) assertTrue(small.free(visible[i], visible.take(i)))
        assertEquals(MAX_STUDIO_PINS, phone.arrange(pins).size)
        assertTrue(StudioArea(40, 100, 1f).arrange(pins).isEmpty())
    }

    @Test fun dockKeepsRoomForAllExistingPinsAcrossRotations() {
        val small = StudioArea(336, 504, 3f)
        assertTrue(small.fitsDock(4))
        assertFalse(small.fitsDock(5))
        assertFalse(StudioArea(504, 336, 3f).fitsDock(4))
        assertFalse(StudioArea(336, 168, 3f).fitsDock(0))
        assertTrue(phone.fitsDock(MAX_STUDIO_PINS))
    }

    @Test fun barsKeepAtLeastOneSlotEvenOnEmptyFaces() {
        for (dock in listOf(false, true)) for (now in listOf(false, true)) {
            val height = 56 + (if (dock) 56 else 0) + (if (now) 48 else 0)
            assertFalse(StudioArea(55, height, 1f).fitsBars(0, dock, now))
            assertFalse(StudioArea(56, height - 1, 1f).fitsBars(0, dock, now))
            val one = StudioArea(56, height, 1f)
            assertTrue(one.fitsBars(0, dock, now))
            assertTrue(one.fitsBars(1, dock, now))
            assertFalse(one.fitsBars(2, dock, now))
        }
    }

    @Test fun barsUseTheIndividualPixelHeightOfEachRowAtFractionalDensity() {
        val exact = StudioArea(320, 617, 2.85f)
        assertTrue(exact.fitsBars(4, dock = true, now = true))
        assertFalse(exact.fitsBars(5, dock = true, now = true))
        val short = StudioArea(320, 616, 2.85f)
        assertFalse(short.fitsBars(3, dock = true, now = true))
        assertTrue(short.fitsBars(4, dock = true, now = false))
        assertTrue(short.fitsBars(4, dock = false, now = true))
        assertEquals(short.fitsDock(4), short.fitsBars(4, dock = true, now = false))
    }

    @Test fun nowAndDockAreIndependentThroughPinEditsAndHistory() {
        val base = StudioLayout(listOf(first), dock = true)
        assertFalse(base.now)
        val both = base.copy(now = true)
        val edited = both.update(first.copy(size = 48)).copy(dock = false)
        assertTrue(edited.now)
        assertTrue(edited.copy(pins = emptyList()).now)
        val history = StudioHistory(base).edit(both).edit(edited)
        assertEquals(both, history.undo().current)
        assertEquals(base, history.undo().undo().current)
        assertEquals(edited, history.undo().redo().current)
    }

    @Test fun tightFacesKeepTheirShortcutsThenDockBeforeNow() {
        val both = StudioLayout(listOf(first, second), dock = true, now = true)
        val short = StudioArea(112, 112, 1f)
        assertEquals(StudioBars(true, false), short.bars(both, true))
        assertEquals(StudioBars(false, true), short.bars(both, false))
        assertEquals(StudioBars(false, false), StudioArea(112, 90, 1f).bars(both, true))
        assertEquals(StudioBars(true, true), phone.bars(both, true))
        assertEquals(StudioBars(false, false), phone.bars(StudioLayout(), true))
    }

    @Test fun dockSettingSurvivesPinEditsAndCanBeUndoneIndependently() {
        val base = StudioLayout(listOf(first))
        assertFalse(base.dock)
        val enabled = base.copy(dock = true)
        val resized = enabled.update(first.copy(size = 48))
        val empty = resized.copy(pins = emptyList(), snap = true)
        assertTrue(resized.dock)
        assertTrue(empty.dock)
        val history = StudioHistory(base).edit(enabled).edit(resized).edit(empty)
        assertTrue(history.undo().current.dock)
        assertFalse(history.undo().undo().undo().current.dock)
        assertEquals(enabled, history.undo().undo().undo().redo().current)
    }

    @Test fun undoRedoAndDiscardOperateOnCompleteSnapshots() {
        val base = StudioLayout(listOf(first))
        val added = base.copy(pins = listOf(first, second))
        val start = StudioHistory(base)
        val end = start.edit(added).edit(added.copy(snap = true))
        assertEquals(added, end.undo().current)
        assertEquals(base, end.undo().undo().current)
        assertEquals(end.current, end.undo().redo().current)
        assertSame(end, end.edit(end.current))
        assertFalse(end.undo().edit(StudioLayout()).canRedo)
        assertFalse(start.canUndo)
        assertSame(start, start.undo())
        assertSame(start, start.redo())
    }
}
