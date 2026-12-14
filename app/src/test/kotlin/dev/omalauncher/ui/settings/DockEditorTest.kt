package dev.omalauncher.ui.settings

import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.withDock
import org.junit.Assert.*
import org.junit.Test

class DockEditorTest {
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
