package dev.omalauncher.ui.home

import androidx.compose.ui.unit.IntRect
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
