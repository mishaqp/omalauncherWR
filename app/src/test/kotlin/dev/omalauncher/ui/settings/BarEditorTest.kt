package dev.omalauncher.ui.settings

import dev.omalauncher.bar.BarButton
import dev.omalauncher.bar.BarDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarEditorTest {
    private val buttons = BarDesign.builtIns.mapIndexed { index, action ->
        BarButton(action, action, "app:org.example/.Main@$index", 20 + index)
    }

    @Test fun movingAcrossTheSearchFieldTakesOneStepAndPreservesBothActions() {
        val design = BarDesign(left = buttons.take(2), right = buttons.drop(2))
        val (crossed, index) = requireNotNull(design.moveButton(1, 1))
        assertEquals(1, index)
        assertEquals(buttons.take(1), crossed.left)
        assertEquals(buttons.drop(1), crossed.right)
        val (swapped, next) = requireNotNull(crossed.moveButton(index, 1))
        assertEquals(2, next)
        assertEquals(listOf(buttons[2], buttons[1]) + buttons.drop(3), swapped.right)
        assertEquals(swapped, BarDesign.parse(swapped.encode()))
    }

    @Test fun allMovesAreReversibleAndCannotPassEitherEdge() {
        for (split in 0..buttons.size) {
            val design = BarDesign(left = buttons.take(split), right = buttons.drop(split))
            for (index in buttons.indices) for (step in listOf(-1, 1)) {
                val move = design.moveButton(index, step)
                if (step < 0 && split > 0 && index == 0 || step > 0 && split < buttons.size && index == buttons.lastIndex) {
                    assertNull(move)
                } else {
                    val (next, selected) = requireNotNull(move)
                    assertEquals(buttons[index], (next.left + next.right)[selected])
                    assertEquals(design to index, next.moveButton(selected, -step))
                }
            }
        }
        assertNull(BarDesign().moveButton(0, 1))
    }

    @Test fun everyPalettePassesContrastChecksAndChangesOnlyTheFiveColors() {
        val original = BarDesign(
            left = buttons.take(1), right = buttons.drop(1), image = "a".repeat(64), opacity = 75, blur = 9,
            mic = false, agent = false, eta = false, animation = "scale", radius = 31, height = 72, font = "serif",
        )
        for (palette in barPalettes) {
            val changed = original.withColors(palette)
            assertEquals(changed, BarDesign.parse(changed.encode()))
            assertEquals(original, changed.withColors(original))
            assertEquals(palette, BarDesign().withColors(changed))
        }
    }
}
