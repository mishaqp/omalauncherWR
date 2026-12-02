package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PulledPanelTest {
    @Test fun brokenControlsOpensItsStockCopy() {
        assertEquals(".stock-controls.owl", resolvePulledPanel("controls.owl") { it == ".stock-controls.owl" })
    }

    @Test fun repairedControlsTakesPriorityOverItsStockCopy() {
        assertEquals("controls.owl", resolvePulledPanel("controls.owl") { true })
    }

    @Test fun otherChoicesNeverFallBackToControls() {
        val available = setOf(".stock-controls.owl", "custom.owl")
        assertEquals("custom.owl", resolvePulledPanel("custom.owl", available::contains))
        assertNull(resolvePulledPanel("broken.owl", available::contains))
        assertNull(resolvePulledPanel("none", available::contains))
        assertNull(resolvePulledPanel("controls.owl") { false })
    }
}
