package dev.omalauncher.ui.home

import dev.omalauncher.widgets.BarModule
import dev.omalauncher.widgets.HyprBar
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.HyprWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyprBarTest {
    @Test fun defaultModulesTrackVisibleWindows() {
        val scene = HyprLayout()
        assertEquals(listOf(BarModule.Menu, BarModule.Windows, BarModule.Add, BarModule.Settings), scene.visibleBarModules())
        val fewer = scene.hide(HyprWindow.Files)
        assertEquals(listOf(BarModule.Menu, BarModule.Windows, BarModule.Add, BarModule.Settings), fewer.visibleBarModules())
        assertEquals(scene.visibleBarModules(), fewer.show(HyprWindow.Files).visibleBarModules())
        val empty = fewer.hide(HyprWindow.Music).hide(HyprWindow.Terminal)
        assertEquals(listOf(BarModule.Menu, BarModule.Add, BarModule.Settings), empty.visibleBarModules())
    }

    @Test fun anEmptyBarGivesBackItsSpace() {
        fun only(vararg modules: BarModule) = HyprLayout(
            style = HyprStyle(bar = HyprBar(hidden = BarModule.entries.toSet() - modules.toSet())),
        )
        assertFalse(only().hasWindowBar())
        assertTrue(only(BarModule.Add).hasWindowBar())
        assertTrue(only(BarModule.Add).hide(HyprWindow.Files).hasWindowBar())
        assertTrue(only(BarModule.Workspaces).hasWindowBar())
        assertFalse(only(BarModule.Windows).copy(hidden = HyprWindow.entries.toSet()).hasWindowBar())
    }

    @Test fun orderSurvivesWindowVisibilityChanges() {
        val bar = HyprBar(order = BarModule.entries.reversed(), hidden = setOf(BarModule.Windows))
        val scene = HyprLayout(style = HyprStyle(bar = bar))
        assertEquals(listOf(BarModule.Settings, BarModule.Add, BarModule.Workspaces, BarModule.Menu), scene.visibleBarModules())
        val next = scene.hide(HyprWindow.Music)
        assertEquals(listOf(BarModule.Settings, BarModule.Add, BarModule.Workspaces, BarModule.Menu), next.visibleBarModules())
    }
}
