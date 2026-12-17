package dev.omalauncher.ui.home

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LauncherStateTest {
    @Test fun drawerMotionTracksTheActualWindowAndIgnoresUnmeasuredFrames() {
        assertEquals(.25f, drawerDragFraction(300f, 1200), .00001f)
        assertEquals(.5f, drawerDragFraction(300f, 600), .00001f)
        assertEquals(-.5f, drawerDragFraction(-300f, 600), .00001f)
        assertEquals(0f, drawerDragFraction(300f, 0), 0f)
        assertEquals(0f, drawerDragFraction(-300f, -1), 0f)
    }

    @Test fun drawerDefaultsAndEtaCoverageRemainIndependent() = runBlocking {
        val state = LauncherState()
        assertTrue(state.drawerClosed)
        assertFalse(state.fullScreen)
        state.statusBarAway = true
        assertTrue(state.fullScreen)
        state.drawer.snapTo(.005f)
        assertFalse(state.drawerClosed)
        assertTrue(state.fullScreen)
        state.drawer.snapTo(.01f)
        assertFalse(state.fullScreen)
        state.drawer.snapTo(.99f)
        assertFalse(state.homeCovered)
        state.drawer.snapTo(0f)
        state.openEta()
        assertTrue(state.homeCovered)
        state.drawer.snapTo(.99f)
        assertTrue(state.homeCovered)
        state.drawer.snapTo(0f)
        assertTrue(state.drawerClosed)
        assertTrue(state.homeCovered)
        state.closeEta()
        assertFalse(state.homeCovered)
        state.shared = "widget"
        assertTrue(state.homeCovered)
        assertFalse(state.fullScreen)
    }

    @Test fun drawerMotionOnlyInvalidatesDesktopAtCoverThresholds() = runBlocking {
        val state = LauncherState()
        state.statusBarAway = true
        state.drawer.snapTo(.05f)
        Snapshot.sendApplyNotifications()
        val observer = SnapshotStateObserver { it() }
        var changes = 0
        observer.start()
        try {
            observer.observeReads(state, { changes++ }) {
                assertFalse(state.drawerClosed)
                assertFalse(state.homeCovered)
                assertFalse(state.fullScreen)
            }
            repeat(90) {
                state.drawer.snapTo(.06f + it * .01f)
                Snapshot.sendApplyNotifications()
            }
            assertEquals(0, changes)
            state.drawer.snapTo(1f)
            Snapshot.sendApplyNotifications()
            assertTrue(state.homeCovered)
            assertEquals(1, changes)
        } finally {
            observer.stop()
        }
    }
}
