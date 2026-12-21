package dev.omalauncher.ui.home

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class LauncherStateTest {
    @Test fun hidingThePromptDropsTheFilterAndPendingMicWithoutClosingTheDrawer() = runBlocking {
        val enabled = mutableStateOf(true)
        val state = LauncherState { enabled.value }
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) { state.watchPromptBar() }
        try {
            state.drawer.snapTo(1f)
            state.query = "filter"
            state.promptRequest = PromptRequest.Listen
            state.barHeight = 120
            enabled.value = false
            assertEquals("", state.query)
            assertNull(state.promptRequest)
            Snapshot.sendApplyNotifications()
            yield()
            assertEquals(0, state.barHeight)
            assertFalse(state.focusStrip())
            assertEquals(1f, state.drawer.value, 0f)
            enabled.value = true
            assertEquals("", state.query)
            assertNull(state.promptRequest)
            state.query = "fresh"
            state.promptRequest = PromptRequest.Type
            assertEquals("fresh", state.query)
            assertEquals(PromptRequest.Type, state.promptRequest)
        } finally {
            watcher.cancelAndJoin()
        }
    }

    @Test fun disabledPromptCannotQueueInputOrARequestForLater() {
        var enabled = false
        val state = LauncherState { enabled }
        state.query = "hidden"
        for (request in PromptRequest.entries) {
            state.promptRequest = request
            enabled = true
            assertNull(state.promptRequest)
            assertEquals("", state.query)
            enabled = false
        }
    }

    @Test fun homeReservesOnlyVisibleControlsOnEachEdge() {
        val bars = GridPad(left = 1, top = 2, right = 3, bottom = 4)
        fun pad(side: HomeSide?, prompt: Int, recent: Int) =
            bars.withControls(side, prompt, recent, gap = 6, outer = 12)
        for (side in listOf(null, HomeSide.Left, HomeSide.Right)) {
            assertEquals(GridPad(13, 14, 15, 16), pad(side, 0, 0))
        }
        assertEquals(GridPad(13, 14, 15, 78), pad(null, 0, 56))
        assertEquals(GridPad(75, 14, 15, 16), pad(HomeSide.Left, 0, 56))
        assertEquals(GridPad(13, 14, 77, 16), pad(HomeSide.Right, 0, 56))
        assertEquals(GridPad(13, 14, 15, 182), pad(null, 116, 56))
        assertEquals(GridPad(129, 14, 15, 16), pad(HomeSide.Left, 48, 56))
        assertEquals(GridPad(13, 14, 69, 16), pad(HomeSide.Right, 48, 0))
    }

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
