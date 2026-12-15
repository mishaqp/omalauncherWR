package dev.omalauncher.ui.files

import dev.omalauncher.linux.GuestEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WindowDirectoriesTest {
    @Test fun activeFolderBelongsOnlyToItsDeskAndRuntime() {
        val folders = WindowDirectories()
        folders.visit("left", "/root/plans")
        folders.visit("right", "phone:/Pictures/trip")
        assertEquals("/root/plans", folders.current("left", installed = true))
        assertEquals("phone:/Pictures/trip", folders.current("right", installed = false))
        assertEquals("phone:/Pictures/trip", folders.current("right", installed = true))
        assertEquals("/root", WindowDirectories().current("left", installed = true))
        folders.forget("left")
        assertEquals("/root", folders.current("left", installed = true))
        assertEquals("phone:/Pictures/trip", folders.current("right", installed = true))
    }

    @Test fun noGuestPathsWhileLinuxIsUnavailable() {
        val folders = WindowDirectories()
        assertEquals("phone:/", folders.current("new", installed = false))
        folders.visit("old", "/root/Docs")
        assertEquals("phone:/", folders.current("old", installed = false))
        assertEquals("/root/Docs", folders.current("old", installed = true))
    }

    @Test fun upLeavesGrantsAtTheFolderPickerAndNeverCrossesIntoLinux() {
        assertEquals("phone:/Music", windowParent("phone:/Music/one"))
        assertEquals("phone:/", windowParent("phone:/Music"))
        assertNull(windowParent("phone:/"))
        assertEquals("/root", windowParent("/root/code"))
        assertEquals("/", windowParent("/root"))
        assertEquals("phone:/", windowParent("/"))
    }

    @Test fun documentNamesCannotNavigateThroughOtherGrants() {
        val rows = listOf("..", "x/y", ".", "", "Book", "Book", "Safe").map {
            GuestEntry(it, "phone:/Music/$it", false, false, 1, 0, null)
        }
        assertEquals(listOf("Safe"), windowDocuments(rows).map { it.name })
    }
}
