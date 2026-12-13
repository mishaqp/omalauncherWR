package dev.omalauncher.widgets

import dev.omalauncher.apps.ShortcutRef
import dev.omalauncher.apps.androidShortcutKey
import dev.omalauncher.widgets.lang.OwlKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedAppTest {
    private fun spec(file: String, kind: OwlKind) = WidgetSpec(File(file), file.removeSuffix(".owl"), 1, 0, null, kind = kind)

    @Test fun aPinnedOwlAppFindsItsFile() {
        val app = spec("hacker-news.owl", OwlKind.App)
        assertEquals(app, listOf(spec("clock.owl", OwlKind.Widget), app).app("hacker-news.owl"))
    }

    @Test fun aPinnedOwlAppThatIsGoneFindsNothing() {
        assertNull(listOf(spec("other.owl", OwlKind.App)).app("gone.owl"))
    }

    @Test fun aFileThatIsNoLongerAnAppFindsNothing() {
        assertNull(listOf(spec("hacker-news.owl", OwlKind.Widget)).app("hacker-news.owl"))
    }

    @Test fun pinningAgainKeepsBothMembersOfATwoAppFolderInOrder() {
        val personal = Shortcut("app:org.chat/.Main", 3, "Chat", folder = "folder:a")
        val work = personal.copy(key = "app:org.chat/.Main@10", profile = 10L)
        val items = mutableListOf(personal, work)
        for (screen in Screen.entries) for (app in listOf(personal, work)) {
            assertFalse(items.pinIfAbsent(app.copy(page = 1, folder = null), screen))
            assertEquals(listOf(personal, work), items)
        }
    }

    @Test fun androidShortcutsKeepTheirProfileAndCanBePinnedOncePerProfile() {
        val ref = ShortcutRef("org.browser", "10#news")
        fun site(profile: Long?) = Shortcut("shortcut:" + androidShortcutKey(ref, profile), 4, "News", profile = profile, androidShortcut = ref)
        val personal = site(null)
        val work = site(10L)
        val items = mutableListOf(personal)
        assertTrue(items.pinIfAbsent(work, Screen.MAIN))
        assertFalse(items.pinIfAbsent(work.copy(page = 2), Screen.COVER))
        assertFalse(items.pinIfAbsent(personal.copy(page = 3), Screen.UNFOLDED))
        assertEquals(listOf(personal, work), items)
    }

    @Test fun linuxAndOwlPinsStayWherePlacedButRemovedPinsCanBeAddedAgain() {
        val linux = Shortcut("linux:news", 2, "News")
        val owl = Shortcut("owl:news.owl", 3, "News", owl = "news.owl")
        val items = mutableListOf(linux)
        assertTrue(items.pinIfAbsent(owl, Screen.MAIN))
        assertFalse(items.pinIfAbsent(owl.copy(page = 1), Screen.MAIN))
        assertFalse(items.pinIfAbsent(linux.copy(page = 5), Screen.MAIN))
        assertEquals(listOf(linux, owl), items)
        items.remove(linux)
        assertTrue(items.pinIfAbsent(linux, Screen.UNFOLDED))
        assertEquals(listOf(owl, linux.copy(page = 1)), items)
    }
}
