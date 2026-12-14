package dev.omalauncher.ui.settings

import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.withDock
import org.junit.Assert.*
import org.junit.Test

class DockEditorTest {
    @Test fun importingOnePageDoesNotClobberEditsToADifferentPage() {
        val glass = DockAppearance.preset("glass")
        val neon = DockAppearance.preset("neon")
        val base = Style().withDock(1, glass)
        val edited = base.withDock(1, null).withDock(2, neon)
        val current = base.withDock(3, glass)
        assertEquals(edited.withDock(3, glass), mergeDockAppearance(base, edited, current))
        assertNull(mergeDockAppearance(base, edited, current.withDock(1, neon)))
        assertNull(mergeDockAppearance(base, edited, current.withDock(2, glass)))
    }

    @Test fun mergingPagesEnforcesTheLimitOnTheResult() {
        val glass = DockAppearance.preset("glass")
        val base = (1..127).fold(Style()) { s, page -> s.withDock(page, glass) }
        val current = base.withDock(128, glass)
        assertNull(mergeDockAppearance(base, base.withDock(129, glass), current))
        assertEquals(current.withDock(1, null).withDock(129, glass),
            mergeDockAppearance(base, base.withDock(1, null).withDock(129, glass), current))
    }

    @Test fun applyingTheDraftOnlyChangesDockKeysAndRejectsRacingEdits() {
        val base = Style()
        val edit = base.withDock(2, DockAppearance.preset("glass"))
        val unrelated = base.with(Style.SHOW_HOME_PROMPT, false).with(Style.HOME_ICON_PAD, 7)
        val result = mergeDockAppearance(base, edit, unrelated)!!
        assertEquals(edit.with(Style.SHOW_HOME_PROMPT, false).with(Style.HOME_ICON_PAD, 7), result)
        assertNull(mergeDockAppearance(base, edit, unrelated.withDock(null, DockAppearance.preset("neon"))))
        assertNull(mergeDockAppearance(base, edit, unrelated.withDock(2, DockAppearance.preset("minimal"))))
    }

    @Test fun sliderCanHitEveryGapAndIconSizeIncludingAuto() {
        for (range in listOf(-1..48, 0..96, 0..16, 60..150)) {
            val values = (-10..500).map { sliderValue(it.toFloat(), 455f, 20f, range) }
            assertEquals(range.toList(), values.distinct())
            assertEquals(range.first, sliderValue(0f, 0f, 20f, range))
        }
    }
}
