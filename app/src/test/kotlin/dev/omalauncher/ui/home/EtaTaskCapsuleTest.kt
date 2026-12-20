package dev.omalauncher.ui.home

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntOffset
import dev.omalauncher.eta.etaCapsuleRemaining
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class EtaTaskCapsuleTest {
    private val page = IntRect(18, 30, 342, 560)

    @Test fun freeSpaceBelowGridUsesActualBounds() {
        val tiles = listOf(IntRect(0, 0, 178, 193), IntRect(182, 0, 362, 193), IntRect(6, 201, 358, 495))
        assertEquals(IntRect(53, 495, 307, 537), etaCapsuleArea(page, tiles, 254, 94, 42))
    }

    @Test fun fullGridAndTinyScreensNeverCoverControls() {
        assertNull(etaCapsuleArea(page, listOf(page), 254, 94, 42))
        assertNull(etaCapsuleArea(page.copy(bottom = 71), emptyList(), 254, 94, 42))
        assertNull(etaCapsuleArea(page.copy(right = 102), emptyList(), 254, 94, 42))
    }

    @Test fun prefersFullStatusAndKeepsRoomForStopInNarrowGaps() {
        val blocks = listOf(IntRect(18, 30, 196, 74))
        assertEquals(IntRect(53, 74, 307, 116), etaCapsuleArea(page, blocks, 254, 94, 42))
        assertEquals(IntRect(196, 30, 342, 72), etaCapsuleArea(page.copy(bottom = 74), blocks, 254, 94, 42))
    }

    @Test fun preferredSpotRespectsThePointerAndBothSidesOfObstacles() {
        val drag = IntOffset(85, 360)
        val empty = etaCapsuleArea(page, emptyList(), 110, 60, 40, drag)
        assertEquals(drag, empty?.center)
        val band = listOf(IntRect(15, 351, 400, 461))
        assertEquals(IntRect(30, 311, 140, 351), etaCapsuleArea(page, band, 110, 60, 40, drag))
        assertEquals(461, etaCapsuleArea(page, band, 110, 60, 40, IntOffset(88, 450))?.top)
        assertEquals(page.right, etaCapsuleArea(page, band, 110, 60, 40, IntOffset(990, 750))?.right)
        assertNull(etaCapsuleArea(page, listOf(page), 110, 60, 40, drag))
    }

    @Test fun nearestFreeSpotAgreesWithAllPossiblePlacementsForTheFixedSize() {
        val random = Random(72)
        val desk = IntRect(5, 9, 35, 43)
        repeat(150) {
            val blocks = List(random.nextInt(9)) {
                val x = random.nextInt(3, 27)
                val y = random.nextInt(5, 39)
                IntRect(x, y, x + 12, y + 9)
            }
            val point = IntOffset(random.nextInt(-10, 56), random.nextInt(-10, 56))
            fun distance(box: IntRect) = (box.center - point).let { it.x * it.x + it.y * it.y }
            val want = (desk.left..desk.right - 12).flatMap { x ->
                (desk.top..desk.bottom - 7).map { y -> IntRect(x, y, x + 12, y + 7) }
            }.filter { candidate -> blocks.none { it.overlaps(candidate) } }.minOfOrNull { distance(it) }
            val placed = etaCapsuleArea(desk, blocks, 12, 12, 7, point)
            assertEquals(want, placed?.let(::distance))
        }
    }

    @Test fun placementsRespectExclusionsAndSafeArea() {
        val random = Random(651)
        repeat(250) {
            val blocks = List(random.nextInt(45)) {
                val x = random.nextInt(-120, 400)
                val y = random.nextInt(-120, 600)
                IntRect(x, y, x + random.nextInt(1, 150), y + random.nextInt(1, 210))
            }
            val spot = etaCapsuleArea(page, blocks, 254, 94, 42) ?: return@repeat
            assertTrue(spot.width in 94..254)
            assertEquals(42, spot.height)
            assertTrue(spot.left >= page.left && spot.right <= page.right && spot.top >= page.top && spot.bottom <= page.bottom)
            assertTrue(blocks.none { it.left < spot.right && it.right > spot.left && it.top < spot.bottom && it.bottom > spot.top })
        }
    }

    @Test fun completionFadesOnceWithoutRestartingAfterPageSwitch() {
        assertEquals(5_000L, etaCapsuleRemaining(100, 100))
        assertEquals(1_500L, etaCapsuleRemaining(3600, 100))
        assertEquals(0L, etaCapsuleRemaining(5100, 100))
        assertEquals(0L, etaCapsuleRemaining(10000, 100))
    }
}
