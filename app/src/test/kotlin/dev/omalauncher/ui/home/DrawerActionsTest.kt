package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerActionsTest {
    private fun results(text: String) = DrawerAction.entries.filter { it.matches(text, it.name) }

    @Test
    fun acceptsLocalizedLabelAndCommonAliases() {
        assertEquals(listOf(DrawerAction.Light), results("  ФОНАр  "))
        assertEquals(listOf(DrawerAction.Wifi), results("Wi-Fi"))
        assertEquals(listOf(DrawerAction.Wifi), results("вай фай"))
        assertEquals(listOf(DrawerAction.Bluetooth), results("блют"))
        assertEquals(listOf(DrawerAction.Dark), results("тёмн"))
        assertEquals(listOf(DrawerAction.Dnd), results("не бесп"))
        assertTrue(DrawerAction.Display.matches("écr", "Écran"))
        assertTrue(DrawerAction.Location.matches("位置", "位置情報"))
    }

    @Test
    fun leavesShortInputAndLongOrUnrelatedPromptsAlone() {
        listOf("", " ", "ф", "wi-fi password", "почему не работает экран", "2 + 2", "xyz", "x".repeat(4096)).forEach {
            assertEquals(emptyList<DrawerAction>(), results(it))
        }
    }

    @Test
    fun canOfferOverlappingOptionsWithoutPickingOne() {
        assertTrue(results("бат").contains(DrawerAction.Battery))
        assertTrue(results("настр").contains(DrawerAction.Launcher))
        assertTrue(results("звук").contains(DrawerAction.Volume))
        assertEquals(listOf(DrawerAction.Notifications), results("увед"))
    }
}
