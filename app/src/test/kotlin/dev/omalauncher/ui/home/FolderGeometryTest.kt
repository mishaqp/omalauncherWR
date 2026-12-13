package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderGeometryTest {
    private val safe = GridPad(8, 24, 8, 84)
    private fun grid(count: Int, width: Int = 400, height: Int = 800) =
        FolderGeometry(width, height, 84f, 90f, 10, count, Density(1f), safe)

    @Test
    fun largeFoldersKeepFourRowsAndHaveNoMissingOrRepeatedApps() {
        for (size in listOf(0, 1, 2, 4, 16, 17, 32, 33, 120)) {
            val g = grid(size)
            assertEquals((0 until size).toList(), (0 until g.pageCount).flatMap { g.indices(it) })
            assertTrue(g.capacity in 1..16)
            assertTrue(g.indices(-1).isEmpty())
            assertTrue(g.indices(g.pageCount).isEmpty())
        }
        assertEquals(1, grid(16).pageCount)
        assertEquals(2, grid(17).pageCount)
        assertEquals(3, grid(48).pageCount)
        assertEquals(grid(48).app(0), grid(48).app(16))
    }

    @Test
    fun smallerWindowsUseFewerCellsAndRespectSystemAndDockInsets() {
        for ((width, height) in listOf(260 to 740, 670 to 340, 250 to 280)) {
            val g = grid(27, width, height)
            assertTrue(g.capacity < 16)
            assertTrue(g.panel.left >= safe.left && g.panel.right <= width - safe.right)
            assertTrue(g.panel.top >= safe.top && g.panel.bottom <= height - safe.bottom)
            for (i in 0 until 27) {
                val r = g.app(i)
                assertTrue(r.width >= 48 && r.height >= 48)
                assertTrue(r.left >= g.body.left && r.right <= g.body.right)
                assertTrue(r.top >= g.body.top && r.bottom <= g.body.bottom)
            }
        }
    }

    @Test
    fun draggingUsesOnlyTheVisiblePageIncludingAPartialLastPage() {
        val g = grid(33)
        val p = g.app(15).center.toOffset()
        assertEquals(15, g.nearest(0, p, 33))
        assertEquals(31, g.nearest(1, p, 33))
        assertEquals(32, g.nearest(2, p, 33))
        assertNull(g.nearest(2, p, 32))
        assertNull(g.nearest(1, p, 0))
    }

    @Test
    fun crossingThePanelBoundaryDoesNotStartANewPageTurn() {
        val g = grid(33)
        val left = Offset(g.panel.left + 1f, g.panel.center.y.toFloat())
        val right = Offset(g.panel.right - 1f, left.y)
        assertEquals(1, g.neighbour(0, right, 28))
        assertEquals(0, g.neighbour(1, left, 28))
        assertNull(g.neighbour(0, left, 28))
        assertNull(g.neighbour(2, right, 28))
        assertNull(g.neighbour(1, g.panel.center.toOffset(), 28))
        assertNull(g.neighbour(1, left - Offset(2f, 0f), 28))
    }

    @Test
    fun hoverMustBeContinuousAndOnTheSameEdge() {
        val h = FolderPageHover()
        assertFalse(h.waiting)
        assertFalse(h.turn(1, 0))
        assertTrue(h.waiting)
        assertFalse(h.turn(1, 449))
        assertFalse(h.turn(null, 450))
        assertFalse(h.waiting)
        assertFalse(h.turn(1, 900))
        assertFalse(h.turn(-1, 1300))
        assertFalse(h.turn(-1, 1600))
        assertTrue(h.turn(-1, 1750))
        assertTrue(h.waiting)
        assertFalse(h.turn(null, 1751))
        assertFalse(h.waiting)
    }

    @Test
    fun aStationaryDragTurnsEvery450msUntilTheLastPageInBothDirections() {
        val g = grid(49)
        for (dir in listOf(1, -1)) {
            val x = if (dir == 1) g.panel.right - 1f else g.panel.left + 1f
            val position = Offset(x, g.panel.center.y.toFloat())
            val hover = FolderPageHover()
            var page = if (dir == 1) 0 else g.pageCount - 1
            val turns = mutableListOf<Long>()
            for (now in 0L..1800L step 50L) {
                if (now > 0 && !hover.waiting) break
                val next = g.neighbour(page, position, 28)
                if (hover.turn(next?.minus(page), now)) {
                    page = requireNotNull(next)
                    turns += now
                }
            }
            assertEquals(listOf(450L, 900L, 1350L), turns)
            assertEquals(if (dir == 1) g.pageCount - 1 else 0, page)
            assertFalse(hover.waiting)
        }
    }

    @Test
    fun aSlowPageAnimationDoesNotLoseTheNextTurn() {
        val hover = FolderPageHover()
        assertFalse(hover.turn(1, 0))
        assertTrue(hover.turn(1, 450))
        assertFalse(hover.turn(1, 900, scrolling = true))
        assertTrue(hover.waiting)
        assertTrue(hover.turn(1, 950))
        assertFalse(hover.turn(1, 1000))
    }

    @Test
    fun wideActionBarClearsTheLeftInset() {
        val g = grid(2, width = 260)
        val bar = IntSize(260 - safe.left - safe.right, 98)
        assertEquals(safe.left, g.actionsAt(0, bar).x)
    }

    @Test
    fun editMenuRemainsOnScreenInLandscape() {
        val g = grid(48, 720, 340)
        val size = IntSize(218, 98)
        for (index in listOf(0, g.capacity - 1, 47)) {
            val top = g.actionsAt(index, size).y
            assertTrue(top >= safe.top)
            assertTrue(top + size.height <= 340 - safe.bottom)
        }
    }
}
