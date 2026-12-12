package dev.omalauncher.ui.home

import android.accessibilityservice.AccessibilityService
import dev.omalauncher.system.GestureResult
import dev.omalauncher.system.SystemGesture
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class SystemGestureTest {
    @Test fun styleFilesCannotAssignSystemActionsOrOverridePrivateChoices() {
        for (setting in listOf(Style.SWIPE_UP, Style.SWIPE_DOWN, Style.DOUBLE_TAP)) {
            for (action in SystemGesture.entries) {
                val injected = StyleFile.decode(mapOf(setting.key to action.id)).style[setting]
                assertEquals(setting.default, gestureChoice(setting, injected, null))
                assertEquals(action.id, gestureChoice(setting, "panel.owl", action))
            }
            assertEquals("panel.owl", gestureChoice(setting, "panel.owl", null))
            assertEquals("none", gestureChoice(setting, "none", null))
        }
        assertEquals("lock", gestureChoice(Style.DOUBLE_TAP, "lock", null))
    }

    @Test fun onlyThreeFixedAndroidActionsCanBeAssigned() {
        val expected =
            mapOf(
                "system:recents" to AccessibilityService.GLOBAL_ACTION_RECENTS,
                "system:notifications" to AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
                "system:quick-settings" to AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS,
            )
        assertEquals(expected.keys, SystemGesture.entries.map { it.id }.toSet())
        for ((key, globalAction) in expected) {
            val sent = mutableListOf<Int>()
            assertEquals(GestureResult.Done, SystemGesture.named(key)!!.perform(true, false, sent::add))
            assertEquals(listOf(globalAction), sent)
        }
        for (id in listOf(null, "4", "system:power", "system:recents.owl", "lock")) assertNull(SystemGesture.named(id))
    }

    @Test fun missingServiceAndSafeModeNeverDispatch() {
        val sent = mutableListOf<Int>()
        for (action in SystemGesture.entries) {
            assertEquals(GestureResult.Unavailable, action.perform(false, false, sent::add))
            assertEquals(GestureResult.Disabled, action.perform(true, true, sent::add))
            assertEquals(GestureResult.NeedsAccess, action.perform(true, false, null))
            assertEquals(GestureResult.Unavailable, action.perform(true, false) { false })
            assertEquals(GestureResult.Unavailable, action.perform(true, false) { throw SecurityException() })
        }
        assertTrue(sent.isEmpty())
    }

    @Test fun shortReversedAndHorizontalDragsDoNotTriggerActions() {
        assertTrue(releasedSystemSwipe(-8f, 4f, -48f, 48f))
        assertTrue(releasedSystemSwipe(8f, -4f, 80f, 48f))
        assertFalse(releasedSystemSwipe(-8f, 1f, -47f, 48f))
        assertFalse(releasedSystemSwipe(-8f, 1f, 85f, 48f))
        assertFalse(releasedSystemSwipe(8f, 90f, 85f, 48f))
    }

    @Test fun serviceRemainsFossOnlyAndDoesNotRequestScreenContentsOrEvents() {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val name = "dev.omalauncher.system.ScreenLock"
        for (source in listOf("main", "play", "foss")) {
            val file = File("src/$source/AndroidManifest.xml")
            if (!file.exists() && source == "play") continue
            val services = parser.parse(file).getElementsByTagName("service")
            val lock = (0 until services.length).map { services.item(it) }.firstOrNull {
                it.attributes.getNamedItem("android:name")?.nodeValue?.endsWith(".system.ScreenLock") == true
            }
            if (source == "foss") {
                assertEquals(name, lock!!.attributes.getNamedItem("android:name").nodeValue)
                assertEquals("android.permission.BIND_ACCESSIBILITY_SERVICE", lock.attributes.getNamedItem("android:permission").nodeValue)
            } else {
                assertNull(lock)
            }
        }
        val config = parser.parse(File("src/foss/res/xml/screen_lock.xml")).documentElement
        assertEquals("false", config.getAttribute("android:canRetrieveWindowContent"))
        assertFalse(config.hasAttribute("android:accessibilityEventTypes"))
        assertFalse(config.hasAttribute("android:canTakeScreenshot"))
    }
}
