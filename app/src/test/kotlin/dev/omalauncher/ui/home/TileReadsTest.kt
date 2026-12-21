package dev.omalauncher.ui.home

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import org.junit.Assert.assertEquals
import org.junit.Test

class TileReadsTest {
    @Test fun anUnrelatedIconBatchDoesNotInvalidateTheShortcutOrItsFolder() {
        val pinned = mutableStateOf("app/One@12")
        val icons = mutableStateMapOf<String, Int>()
        val masks = mutableStateMapOf<String, Int>()
        val mono = mutableStateOf(false)
        val icon = tileState { (if (mono.value) masks else icons)[pinned.value] }
        val observer = SnapshotStateObserver { it() }
        var changes = 0
        val changed: (Int) -> Unit = { changes += it }
        fun check(expected: Int?, expectedChanges: Int) {
            Snapshot.sendApplyNotifications()
            assertEquals(expectedChanges, changes)
            observer.observeReads(1, changed) { assertEquals(expected, icon.value) }
        }
        observer.start()
        try {
            check(null, 0)
            repeat(24) { frame ->
                repeat(8) { icons["app/$frame@$it"] = it }
                check(null, 0)
            }
            icons[pinned.value] = 1
            check(1, 1)
            icons["app/One@13"] = 2
            check(1, 1)
            pinned.value = "app/Two@12"
            check(null, 2)
            masks[pinned.value] = 3
            check(null, 2)
            mono.value = true
            check(3, 3)
            icons.clear()
            check(3, 3)
            masks.clear()
            check(null, 4)
        } finally {
            observer.stop()
        }
    }

    @Test fun prewarmingOneTileLeavesItsNeighboursAloneUntilTheyAreNeeded() {
        val made = TilesMadeOutOfSight()
        val near = tileState { "near" in made }
        val far = tileState { "far" in made }
        val observer = SnapshotStateObserver { it() }
        val changed = mutableListOf<String>()
        val invalidate: (String) -> Unit = { changed += it }
        fun listen() {
            observer.observeReads("near", invalidate) { near.value }
            observer.observeReads("far", invalidate) { far.value }
        }
        observer.start()
        try {
            listen()
            made.make("near")
            Snapshot.sendApplyNotifications()
            assertEquals(listOf("near"), changed)
            listen()
            made.make("far")
            Snapshot.sendApplyNotifications()
            assertEquals(listOf("near", "far"), changed)
            listen()
            made.keepOnly(setOf("far"))
            Snapshot.sendApplyNotifications()
            assertEquals(listOf("near", "far", "near"), changed)
        } finally {
            observer.stop()
        }
    }
}
