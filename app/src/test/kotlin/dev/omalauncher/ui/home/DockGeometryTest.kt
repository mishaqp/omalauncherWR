package dev.omalauncher.ui.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.Style
import org.junit.Assert.*
import org.junit.Test

class DockGeometryTest {
    private val classic = DockAppearance.from(Style())
    private fun geometry(length: Int, count: Int, appearance: DockAppearance = classic) =
        dockGeometry(length, Density(1f), count, appearance)

    @Test fun classicKeepsTheOldWidthAndScrollThreshold() {
        val old = geometry(400, 4)
        assertEquals(288, old.length)
        assertEquals(listOf(72, 72, 72, 72), old.slots)
        assertTrue(old.gaps.all { it == 0 })
        assertFalse(old.scroll)
        assertNull(old.highlight)
        assertFalse(geometry(384, 8).scroll)
        val short = geometry(383, 8)
        assertTrue(short.scroll)
        assertEquals(448, short.length)
    }

    @Test fun spacesBelongToSlotsEvenIfAppCountChanges() {
        val style = classic.copy(gap = 6, after = setOf(1, 3, 5), extra = 20)
        val four = geometry(400, 4, style)
        assertEquals(listOf(26, 6, 26), four.gaps)
        assertEquals(250, four.length)
        assertEquals(listOf(26, 6), geometry(400, 3, style).gaps)
        assertEquals(48, geometry(400, 1, style).length)
        assertTrue(geometry(250, 4, style.copy(gap = 7)).scroll)
        assertFalse(four.scroll)
    }

    @Test fun explicitGapsSizeTargetsUsingBothTheDockAndPositionScales() {
        val options = classic.copy(gap = 4, scales = listOf(150, 125, 100, 60))
        val small = dockGeometry(204, Density(1f), 4, options, iconScale = 50)
        assertEquals(listOf(48, 48, 48, 48), small.slots)
        assertFalse(small.scroll)
        val large = dockGeometry(400, Density(1f), 4, options, iconScale = 130)
        assertEquals(listOf(56, 56, 52, 48), large.slots)
        assertEquals(geometry(400, 4), dockGeometry(400, Density(1f), 4, classic, iconScale = 130))
    }

    @Test fun oddCountsHighlightAnExistingSlotAndEvenCountsOpenTheMiddle() {
        val centered = classic.copy(gap = 2, center = true)
        val odd = geometry(420, 5, centered)
        assertEquals(2, odd.highlight)
        assertTrue(odd.slots[2] > odd.slots[0])
        assertEquals(odd.slots, odd.slots.reversed())
        val even = geometry(420, 4, centered)
        assertNull(even.highlight)
        assertEquals(4, even.slots.size)
        assertTrue(even.gaps[1] > even.gaps[0])
        assertEquals(even.gaps.first(), even.gaps.last())
        assertNull(geometry(420, 5, centered.copy(center = false)).highlight)
    }

    @Test fun spreadUsesTheRemainderAndReservesSpaceForTheEndsOfTheCapsule() {
        val style = classic.copy(preset = "neon", align = "spread", gap = 0, after = setOf(2), extra = 15)
        val dock = geometry(393, 4, style)
        assertFalse(dock.scroll)
        assertEquals(393, dock.length)
        assertTrue(dock.inset > 0)
        assertTrue(dock.gaps[1] >= dock.gaps[0] + 14)
        assertTrue(geometry(393, 1, style).gaps.isEmpty())
    }

    @Test fun narrowDocksScrollWithoutShrinkingTargetsAtFractionalDensities() {
        for (d in listOf(1f, 1.5f, 2.625f, 3.125f)) with(Density(d)) {
            for (n in 1..8) for (width in 260..450 step 7) for (gap in listOf(-1, 0, 4, 17, 48)) {
                val options = classic.copy(
                    preset = "glass", center = true, gap = gap, after = setOf(1, 6, 7), extra = 44,
                    align = "spread", scales = List(8) { if (it == 2) 150 else 60 },
                )
                val px = width.dp.roundToPx()
                val dock = dockGeometry(px, this, n, options)
                assertEquals(n, dock.slots.size)
                assertEquals(n - 1, dock.gaps.size)
                assertTrue(dock.slots.all { it >= 48.dp.roundToPx() })
                assertTrue(dock.gaps.all { it >= gap.dp.roundToPx() })
                assertEquals(dock.length > px, dock.scroll)
                if (n > 1 && !dock.scroll) assertEquals(px, dock.length)
            }
        }
    }
}
