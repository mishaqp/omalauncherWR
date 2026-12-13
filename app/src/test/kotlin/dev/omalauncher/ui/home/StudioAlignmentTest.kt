package dev.omalauncher.ui.home

import org.junit.Assert.*
import org.junit.Test

class StudioAlignmentTest {
    private val phone = StudioArea(1220, 2480, 3f)
    private val left = StudioPin("l:left", .2f, .35f, 48, 70, true)
    private val middle = StudioPin("l:middle", .6f, .4f, 24)
    private val right = StudioPin("l:right", .9f, .45f)
    private val other = StudioPin("l:untouched", .7f, .15f)
    private val layout = StudioLayout(listOf(other, right, left, middle), dock = true, now = true)
    private val keys = setOf(left.key, middle.key, right.key)
    private val row = StudioAlignment(keys, StudioAxis.Row)
    private val column = StudioAlignment(keys, StudioAxis.Column)

    @Test fun equalSpacingPreservesOrderStylesAndUnselectedPositions() {
        val preview = row.preview(layout, phone)!!
        assertEquals(layout.pins.map { it.key }, preview.pins.map { it.key })
        val result = preview.pins
        assertSame(other, result.first())
        assertEquals(left.copy(y = .4f), result[2])
        assertEquals(middle.copy(x = .55f), result[3])
        assertEquals(right.copy(y = .4f), result[1])
        assertEquals(layout.copy(pins = result), preview)
        assertEquals(preview, row.preview(preview, phone))
    }

    @Test fun columnPreservesTopToBottomOrderAndExpandsWithoutOverlapping() {
        val aligned = column.preview(layout, phone)!!.pins
        val group = listOf(aligned[2], aligned[3], aligned[1])
        assertEquals(1, group.map { it.x }.distinct().size)
        for ((a, b) in group.zipWithNext()) assertEquals(168f, (b.y - a.y) * phone.height, .001f)
        assertEquals(.4f, group[1].y, .00001f)
        assertEquals(aligned, phone.arrange(aligned))
    }

    @Test fun rotatingTheLineAtAnEdgeKeepsTheWholeGroupReachable() {
        val area = StudioArea(168, 224, 1f)
        val stack = listOf(left, middle, right).mapIndexed { i, p -> p.copy(x = 1f, y = (i + .5f) / 4) }
        val result = row.preview(StudioLayout(stack), area)!!.pins
        result.forEachIndexed { index, p -> assertEquals(28f + index * 56, p.x * area.width, .001f) }
        assertEquals(result, area.arrange(result))
    }

    @Test fun gridAlignmentUsesEqualCellIntervalsAtFractionalDensity() {
        val area = StudioArea(1130, 1920, 2.85f)
        for (alignment in listOf(row, column)) {
            val result = alignment.preview(layout.copy(snap = true), area)!!.pins.filter { it.key in keys }
            result.forEach { assertEquals(it, area.position(it, it.x, it.y, true)) }
            val (a, b, c) = result.sortedBy { it.x + it.y }
            assertEquals(a.x + c.x, 2 * b.x, .00001f)
            assertEquals(a.y + c.y, 2 * b.y, .00001f)
        }
    }

    @Test fun repeatingAlignmentNearTheEdgeDoesNotCreateAnInvisibleUndoStep() {
        val area = StudioArea(1374, 1619, 2.85f)
        val pins = List(6) { StudioPin("l:$it", .2856f + it * .14f, (it + 1) / 8f) }
        val group = StudioAlignment(pins.map { it.key }.toSet(), StudioAxis.Row)
        val preview = group.preview(StudioLayout(pins), area)!!
        val history = StudioHistory(preview)
        assertSame(history, history.edit(group.preview(preview, area)!!))
    }

    @Test fun rejectsBlockedAndImpossibleArrangementsWithoutChangingOtherShortcuts() {
        val blocker = other.copy(x = .55f, y = .4f)
        val blocked = layout.update(blocker).update(middle.copy(y = .7f)).update(right.copy(y = .15f))
        assertEquals(blocked.pins, phone.arrange(blocked.pins))
        assertNull(row.preview(blocked, phone))
        assertNull(row.preview(layout, StudioArea(167, 224, 1f)))
        assertNull(column.preview(layout, StudioArea(224, 167, 1f)))
        assertNull(row.preview(layout, StudioArea(0, 0, 3f)))
        assertNull(row.preview(layout, StudioArea(168, 56, 1f)))
        assertNull(row.copy(keys = keys + "l:missing").preview(layout, phone))
    }

    @Test fun togglingSelectionRequiresAnExplicitDirectionAndAtLeastTwoPins() {
        val empty = StudioAlignment(emptySet())
        val pair = empty.toggle(left.key).toggle(right.key)
        assertNull(pair.preview(layout, phone))
        assertNotNull(pair.copy(axis = StudioAxis.Row).preview(layout, phone))
        val one = pair.toggle(left.key)
        assertNull(one.copy(axis = StudioAxis.Column).preview(layout, phone))
        assertEquals(empty, one.toggle(right.key))
        assertEquals(pair, row.toggle(middle.key))
    }
}
