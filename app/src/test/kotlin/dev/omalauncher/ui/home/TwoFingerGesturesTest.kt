package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import dev.omalauncher.theme.DesktopStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TwoFingerGesturesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val left = Offset(0f, 90f)
    private val right = Offset(160f, 90f)

    @Test fun verticalSwipesNeedBothFingersGoingTheSameWay() {
        assertEquals(Style.TWO_FINGER_UP, twoFingerMove(left, right, Offset(5f, 40f), Offset(156f, 39f), 48f))
        assertEquals(Style.TWO_FINGER_DOWN, twoFingerMove(left, right, Offset(0f, 138f), Offset(160f, 138f), 48f))
        assertNull(twoFingerMove(left, right, Offset(0f, 137f), Offset(160f, 137f), 48f))
        assertNull(twoFingerMove(left, right, Offset(0f, 190f), right, 48f))
    }

    @Test fun pinchingAndSpreadingUseChangeInDistanceRegardlessOfScreenOrientation() {
        assertEquals(Style.PINCH_IN, twoFingerMove(left, right, Offset(24f, 90f), Offset(136f, 90f), 48f))
        assertEquals(Style.PINCH_OUT, twoFingerMove(left, right, Offset(-24f, 90f), Offset(184f, 90f), 48f))
        val top = Offset(80f, 20f)
        val bottom = Offset(80f, 220f)
        assertEquals(Style.PINCH_IN, twoFingerMove(top, bottom, Offset(80f, 50f), Offset(80f, 195f), 48f))
        assertEquals(Style.PINCH_OUT, twoFingerMove(bottom, top, Offset(80f, 252f), Offset(80f, 0f), 48f))
    }

    @Test fun leavesPageTurnsAndAmbiguousDiagonalMovementAlone() {
        assertNull(twoFingerMove(left, right, Offset(80f, 90f), Offset(238f, 92f), 48f))
        assertNull(twoFingerMove(left, right, Offset(80f, 10f), Offset(240f, 10f), 48f))
        assertNull(twoFingerMove(left, right, Offset(25f, 40f), Offset(135f, 40f), 48f))
    }

    @Test fun aSecondFingerCannotHijackALongPressOrAnExistingDrag() {
        assertTrue(twoFingerStart(250, 7f, 8f))
        assertFalse(twoFingerStart(251, 0f, 8f))
        assertFalse(twoFingerStart(20, 8f, 8f))
    }

    @Test fun defaultsLeaveOlderHomesUntouchedAndNewDestinationsRoundTrip() {
        val old = StyleFile.decode(mapOf("gestures.swipe-down" to "panel.owl")).style
        assertTrue(Style.TWO_FINGER_GESTURES.all { old[it] == Gestures.NONE })
        assertEquals(setOf("version", "gestures.swipe-down"), StyleFile.encode(emptyMap(), old).keys)
        val custom = old.with(Style.TWO_FINGER_UP, "drawer.owl")
            .with(Style.TWO_FINGER_DOWN, "tools.owl").with(Style.PINCH_IN, "pages").with(Style.PINCH_OUT, "settings")
        val stage = tmp.newFolder()
        DesktopStyle.export(tmp.newFolder(), stage, custom)
        assertEquals(custom, DesktopStyle.validate(stage))
    }

    @Test fun unsafeStyleAndUnknownPrivateKeysAreNotTransferable() {
        val bad = Style().with(Style.TWO_FINGER_UP, "system:recents")
            .with(Style.TWO_FINGER_DOWN, "a:org.example/.Main").with(Style.PINCH_IN, "lock").with(Style.PINCH_OUT, "../bad.owl")
        val stage = tmp.newFolder()
        DesktopStyle.export(tmp.newFolder(), stage, bad)
        assertEquals(Style(), DesktopStyle.validate(stage))
        val injected = Versioned.write(1, JSONObject().put(Style.PINCH_IN.key, "system:root"))
        assertThrows(IllegalArgumentException::class.java) { DesktopGestures.decode(injected) }
    }

    @Test fun bothLegacyAndAllSevenPrivateDestinationsFitTheBackup() {
        val legacy = mapOf("gestures.swipe-up" to "system:notifications")
        assertEquals(legacy, DesktopGestures.decode(DesktopGestures.encode(legacy)))
        val app = GestureAction.application("a:org.example/.Main@4")!!
        val all = Style.GESTURES.associate { it.key to app.stored() }
        assertEquals(7, all.size)
        assertEquals(all, DesktopGestures.decode(DesktopGestures.encode(all)))
        val mixed = legacy + mapOf(Style.PINCH_IN.key to "system:recents", Style.TWO_FINGER_UP.key to app.stored())
        assertEquals(mixed, DesktopGestures.decode(DesktopGestures.encode(mixed)))
    }
}
