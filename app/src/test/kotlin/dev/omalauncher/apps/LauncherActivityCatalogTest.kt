package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class LauncherActivityCatalogTest {
    private data class Entry(val component: String, val label: String)

    @Test fun missingLocalActivitiesAreAddedAndLauncherMetadataWins() {
        val primary = Entry("org.example/.MainActivity", "Launcher label")
        val morphe = Entry("app.morphe.manager/.MainActivity_Default", "Morphe")
        val termux = Entry("com.termux/.app.TermuxActivity", "Termux")

        val rows = supplementCurrentLauncherActivities(0, 0, listOf(primary), Entry::component) { known ->
            assertEquals(setOf(primary.component), known)
            listOf(primary.copy(label = "Package manager label"), morphe, termux, morphe)
        }

        assertEquals(listOf(primary, morphe, termux), rows)
        assertSame(primary, rows.first())
    }

    @Test fun twoDistinctLauncherComponentsInOnePackageAreNotTreatedAsDuplicates() {
        val first = Entry("org.example/.Editor", "Editor")
        val second = Entry("org.example/.Viewer", "Viewer")
        val rows = supplementCurrentLauncherActivities(0, 0, listOf(first), Entry::component) { listOf(second) }
        assertEquals(listOf(first, second), rows)
    }

    @Test fun otherProfilesNeverUseTheLocalPackageManagerQuery() {
        val primary = listOf(Entry("com.termux/.app.TermuxActivity", "Termux work"))
        val rows = supplementCurrentLauncherActivities(10, 0, primary, Entry::component) {
            error("The local query must not populate another profile")
        }
        assertSame(primary, rows)
    }

    @Test fun anEmptyLauncherAppsResultCanStillBeSupplementedForTheCurrentUser() {
        val termux = Entry("com.termux/.app.TermuxActivity", "Termux")
        val rows = supplementCurrentLauncherActivities(27, 27, emptyList(), Entry::component) { listOf(termux) }
        assertEquals(listOf(termux), rows)
    }

    @Test fun aBrokenOrBlankLabelDoesNotAbortTheCatalog() {
        assertEquals("Chat", launcherActivityLabel("org.chat") { "Chat" })
        assertEquals("org.chat", launcherActivityLabel("org.chat") { "  " })
        assertEquals("org.chat", launcherActivityLabel("org.chat") { error("label unavailable") })
    }

    @Test fun failedQueriesCannotPublishAnEmptyCurrentProfile() {
        for ((primary, local) in listOf(null to null, null to emptyList<Entry>(), emptyList<Entry>() to null)) {
            assertThrows(IllegalStateException::class.java) {
                supplementCurrentLauncherActivities(0, 0, primary, Entry::component) { local }
            }
        }
        assertEquals(emptyList<Entry>(), supplementCurrentLauncherActivities(0, 0, emptyList(), Entry::component) { emptyList() })
    }

    @Test fun eitherSourceCanSupplyLocalAppsWhileAnUnavailableWorkProfileStaysSeparate() {
        val apps = listOf(Entry("org.chat/.Main", "Chat"))
        assertEquals(apps, supplementCurrentLauncherActivities(0, 0, null, Entry::component) { apps })
        assertEquals(apps, supplementCurrentLauncherActivities(0, 0, apps, Entry::component) { null })
        assertEquals(emptyList<Entry>(), supplementCurrentLauncherActivities(10, 0, null, Entry::component) { apps })
    }
}
