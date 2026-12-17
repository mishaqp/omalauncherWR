package dev.omalauncher.apps

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LauncherActivityCatalogTest {
    private data class Entry(val component: String, val label: String)

    @Test fun aBrokenBinderLabelFallsBackWithoutLosingTheRestOfTheCatalog() {
        val labels = listOf("clock", "mail", "maps", "files").map { pkg ->
            launcherLabel(pkg) {
                when (pkg) {
                    "mail" -> error("binder failure")
                    "maps" -> "   "
                    else -> pkg.uppercase()
                }
            }
        }
        assertEquals(listOf("CLOCK", "mail", "maps", "FILES"), labels)
    }

    @Test(expected = CancellationException::class)
    fun cancelledReloadCannotPublishFallbackLabels() {
        launcherLabel("mail") { throw CancellationException() }
    }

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
}
