package dev.omalauncher.androidwindow

import android.content.ComponentName
import dev.omalauncher.widgets.HyprWindow
import org.junit.Assert.*
import org.junit.Test

class AndroidSlotsTest {
    private val slots = AndroidSlots()
    private fun attach(page: String, kind: HyprWindow, channel: Int): AndroidTile {
        val app = ComponentName("example.notes", "example.notes.Main")
        return AndroidTile(page, kind, app, "Notes", RecentWindow(100 + channel, app, 10123), channel)
            .also(slots::add)
    }

    @Test fun pageTransferKeepsTheSameTaskAndChannelWithoutOpeningAFourthDisplay() {
        val notes = attach("desk", HyprWindow.Files, 1)
        val other = attach("second", HyprWindow.Music, 2)
        attach("third", HyprWindow.Terminal, 3)
        notes.live = true
        assertFalse(slots.transfer(notes, "", HyprWindow.Music))
        assertFalse(slots.transfer(notes, "second", HyprWindow.Music))
        assertFalse(slots.transfer(notes, "desk", HyprWindow.Terminal))
        assertSame(other, slots.at("second", HyprWindow.Music))
        assertTrue(slots.transfer(notes, "second", HyprWindow.Files))
        assertNull(slots.at("desk", HyprWindow.Files))
        assertSame(notes, slots.at("second", HyprWindow.Files))
        assertEquals(101, notes.recent?.taskId)
        assertEquals(1, notes.channel)
        assertTrue(notes.live)
        assertEquals(3, slots.tiles.size)
        assertFalse(slots.canPlace("desk", HyprWindow.Terminal, null))
        assertTrue(slots.transfer(notes, "another", HyprWindow.Terminal))
        assertNull(slots.at("second", HyprWindow.Files))
        assertSame(notes, slots.at("another", HyprWindow.Terminal))
        slots.remove(notes)
        assertFalse(slots.transfer(notes, "desk", HyprWindow.Files))
    }

    @Test fun swapsKeepIdentityAndDoNotTouchOtherPages() {
        val a = attach("desk", HyprWindow.Terminal, 1)
        val b = attach("desk", HyprWindow.Files, 2)
        val d = attach("other", HyprWindow.Terminal, 4)
        a.live = true
        b.error = "UNAVAILABLE"
        assertTrue(slots.move(a, HyprWindow.Files))
        assertSame(a, slots.at("desk", HyprWindow.Files))
        assertSame(b, slots.at("desk", HyprWindow.Terminal))
        assertNull(slots.at("desk", HyprWindow.Music))
        assertSame(d, slots.at("other", HyprWindow.Terminal))
        assertEquals(101, a.recent?.taskId)
        assertTrue(a.live)
        assertEquals("UNAVAILABLE", b.error)
        assertFalse(slots.move(a, HyprWindow.Files))
    }

    @Test fun aPreviousSurfaceCannotBecomeCurrentAfterMovingBackToTheSameSlot() {
        val notes = attach("desk", HyprWindow.Music, 1)
        val old = notes.placement
        assertTrue(slots.transfer(notes, "second", HyprWindow.Music))
        assertTrue(slots.transfer(notes, "desk", HyprWindow.Music))
        assertNotSame(old, notes.placement)
        val files = attach("desk", HyprWindow.Files, 2)
        val firstNotes = notes.placement
        val firstFiles = files.placement
        assertTrue(slots.move(notes, HyprWindow.Files))
        assertTrue(slots.move(notes, HyprWindow.Music))
        assertNotSame(firstNotes, notes.placement)
        assertNotSame(firstFiles, files.placement)
    }

    @Test fun aReleasedSessionCannotDisplaceItsReplacement() {
        val old = attach("desk", HyprWindow.Music, 1)
        slots.remove(old)
        val current = attach("desk", HyprWindow.Music, 2)
        assertFalse(slots.move(old, HyprWindow.Files))
        slots.remove(old)
        assertSame(current, slots.at("desk", HyprWindow.Music))
        assertTrue(slots.move(current, HyprWindow.Terminal))
        assertNull(slots.at("desk", HyprWindow.Music))
        assertSame(current, slots.at("desk", HyprWindow.Terminal))
    }

    @Test fun duplicateTaskIdsAndUnboundedDisplaysAreRejectedBeforeReplacement() {
        assertEquals(3, WindowProtocol.MAX_WINDOWS)
        repeat(WindowProtocol.MAX_WINDOWS) { attach("desk$it", HyprWindow.Terminal, it + 1) }
        assertFalse(slots.canPlace("another", HyprWindow.Music, null))
        assertFalse(slots.canPlace("desk0", HyprWindow.Terminal, 102))
        assertFalse(slots.canPlace("desk0", HyprWindow.Terminal, 0))
        assertTrue(slots.canPlace("desk0", HyprWindow.Terminal, 201))
        assertFalse(slots.canPlace("", HyprWindow.Files, 203))
        slots.remove(slots.tiles.first())
        assertTrue(slots.canPlace("desk0", HyprWindow.Music, 101))
    }

    @Test fun restoreWaitsForAcknowledgementAndRefusalKeepsTheLiveSession() {
        val notes = attach("desk", HyprWindow.Files, 7)
        val other = attach("desk", HyprWindow.Terminal, 8)
        notes.live = true
        var committed = 0
        assertTrue(slots.requestReturn(notes) { committed++ })
        assertSame(notes, slots.at("desk", HyprWindow.Files))
        assertTrue(notes.returning)
        assertFalse(slots.requestReturn(notes) { error("duplicate request") })
        assertFalse(slots.move(other, HyprWindow.Files))
        assertFalse(slots.move(notes, HyprWindow.Music))
        assertFalse(slots.transfer(notes, "another", HyprWindow.Music))
        slots.refuseReturn(notes)
        assertEquals(0, committed)
        assertFalse(notes.returning)
        assertTrue(notes.live)
        assertSame(notes, slots.at("desk", HyprWindow.Files))
        assertEquals(107, notes.recent?.taskId)
        assertTrue(slots.requestReturn(notes) {
            assertNull(slots.at("desk", HyprWindow.Files))
            committed++
        })
        slots.remove(notes, returned = true)
        slots.remove(notes, returned = true)
        assertEquals(1, committed)
        assertSame(other, slots.at("desk", HyprWindow.Terminal))
    }

    @Test fun anUnexpectedDisconnectDoesNotCommitThePendingReplacement() {
        val lost = attach("desk", HyprWindow.Files, 11)
        assertTrue(slots.requestReturn(lost) { error("there was no positive acknowledgement") })
        slots.remove(lost)
        val new = attach("desk", HyprWindow.Files, 12)
        slots.remove(lost, returned = true)
        assertFalse(slots.requestReturn(lost) {})
        assertSame(new, slots.at("desk", HyprWindow.Files))
    }
}
