package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DockPreviewTest {
    @Test fun hidingDotsStopsAtFourIconsOnceThereIsAQuickTarget() {
        val preview = DockPreview<String>(showDots = false)
        assertFalse(preview.needsDot)
        repeat(4) { preview.add("app$it", paused = true, hasDot = true) }
        assertFalse(preview.dot)
        assertFalse(preview.complete)
        preview.add("camera", paused = false, hasDot = false)
        assertEquals("camera", preview.quick)
        assertEquals(listOf("camera", "app0", "app1", "app2"), preview.icons)
        assertTrue(preview.complete)
    }

    @Test fun firstAvailableAppIsAlsoFirstInThePreview() {
        val preview = DockPreview<String>()
        assertTrue(preview.needsDot)
        preview.add(null, paused = false, hasDot = false)
        preview.add("work", paused = true, hasDot = false)
        preview.add("music", paused = false, hasDot = false)
        preview.add("chat", paused = false, hasDot = false)

        assertEquals("music", preview.quick)
        assertEquals(listOf("music", null, "work", "chat"), preview.icons)
        assertFalse(preview.complete)
        preview.add("news", paused = false, hasDot = true)
        assertFalse(preview.needsDot)
        assertTrue(preview.dot)
        assertTrue(preview.complete)
        assertEquals("music", preview.quick)
        assertEquals(4, preview.icons.size)
    }

    @Test fun anEarlyNotificationDoesNotHideTheFirstRunnableAppPastFourSlots() {
        val preview = DockPreview<String>()
        preview.add("work", paused = true, hasDot = true)
        repeat(3) { preview.add(null, paused = false, hasDot = false) }
        assertFalse(preview.complete)
        assertNull(preview.quick)
        preview.add("camera", paused = false, hasDot = false)
        assertTrue(preview.complete)
        assertEquals("camera", preview.quick)
        assertEquals(listOf("camera", "work", null, null), preview.icons)
    }

    @Test fun missingOrPausedAppsDoNotBecomeLongPressTargets() {
        val preview = DockPreview<String>()
        preview.add(null, paused = false, hasDot = false)
        preview.add("work", paused = true, hasDot = false)
        assertNull(preview.quick)
        assertFalse(preview.dot)
        assertEquals(listOf(null, "work"), preview.icons)
    }

    @Test fun movingAnAppToTheFrontChangesTheTargetWithoutChangingStoredKeys() {
        val original = DockLayout().addFolder("Music", "a:Radio").addToFolder(0, "l:player")
        val edited = original.moveInFolder(0, 1, 0)
        fun target(layout: DockLayout): String? {
            val preview = DockPreview<String>()
            for (key in layout.items.single().keys) preview.add(key, paused = false, hasDot = false)
            return preview.quick
        }

        assertEquals("a:Radio", target(original))
        assertEquals("l:player", target(edited))
        assertEquals(listOf("l:player", "a:Radio"), edited.items.single().keys)
    }
}
