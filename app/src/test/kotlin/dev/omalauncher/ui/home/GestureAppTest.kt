package dev.omalauncher.ui.home

import dev.omalauncher.system.SystemGesture
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GestureAppTest {
    private val personal = "a:org.example/.Main"
    private val work = "$personal@17"

    @Test fun appSelectionSurvivesRestartWithoutRequiringAccessibility() {
        for (key in listOf(personal, work)) {
            val assigned = GestureAction.application(key)!!
            val restored = GestureAction.read(assigned.stored())
            assertEquals(assigned, restored)
            assertEquals(key, restored?.id)
            assertEquals(assigned, restored?.enabled(false))
        }
    }

    @Test fun oldSystemSelectionsStillUseTheirOriginalIdsAndRespectSafeMode() {
        for (gesture in SystemGesture.entries) {
            val restored = GestureAction.read(gesture.id)!!
            assertEquals(gesture.id, restored.stored())
            assertEquals(restored, GestureAction.read(gesture.id))
            assertEquals(gesture.id, restored.enabled(true)?.id)
            assertNull(restored.enabled(false))
        }
    }

    @Test fun aRemovedActivityOrProfileDoesNotFallBackToAnotherApp() {
        val assigned = GestureAction.application(work)!!
        val key = work.removePrefix("a:")
        val apps = mutableMapOf("org.example/.Main" to 1, "org.example/.Main@4" to 2, "org.example/.Other@17" to 3)
        assertNull(assigned.resolve(apps))
        apps[key] = 4
        assertEquals(4, assigned.resolve(apps))
        apps.remove(key)
        assertNull(assigned.resolve(apps))
    }

    @Test fun stylesCannotAssignApps() {
        for (setting in listOf(Style.SWIPE_UP, Style.SWIPE_DOWN, Style.DOUBLE_TAP)) {
            val injected = StyleFile.decode(mapOf(setting.key to personal)).style[setting]
            assertEquals(setting.default, gestureChoice(setting, injected, null))
            assertEquals(setting.default, gestureChoice(setting, personal, null))
            assertEquals("panel.owl", gestureChoice(setting, "panel.owl", null))
            assertEquals("a:custom.owl", gestureChoice(setting, "a:custom.owl", null))
        }
    }

    @Test fun staleOrMalformedIdsNeverBecomeLaunchActions() {
        for (invalid in listOf("", "l:terminal", "o:face.owl", "s:org.example/.Main", "a:org.example", "a:/main",
            "system:recents", "a:org.example/.Main#shortcut", "a:org.example/.Main@-1", "a:a:org.example/.Main", "$work\n")) {
            assertNull(invalid, GestureAction.application(invalid))
            assertNull(invalid, GestureAction.read(Versioned.write(1, JSONObject().put("app", invalid))))
        }
        val app = JSONObject().put("app", personal)
        for (invalid in listOf(null, "drawer.owl", personal, "{", app.toString(), Versioned.write(2, app),
            Versioned.write(1, app) + "trailing", Versioned.write(1, JSONObject().put("app", 4)))) {
            assertNull(invalid, GestureAction.read(invalid))
        }
    }
}
