package dev.omalauncher.upgrade

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PersonalUpgradeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val base get() = tmp.root
    private val manifest get() = File(base, "launcher-managed.json")
    private val layout get() = File(base, "home/layout.toml")
    private val backup get() = File(base, "home/layout.personal40-backup.toml")

    private fun personalManifest() {
        val marker = File(base, "widgets/.stock-ash-controls.owl")
        ManagedFiles(base, manifest).sync(listOf(Managed.text(marker, Policy.Owned) { "legacy stock asset" }))
    }

    @Test fun savesExactPersonalLayoutOnceBeforeStockCanRewriteIt() {
        personalManifest()
        val original = """[[page]]
tiles = [{ android = "my.app/.Tile", id = 1024, x = 1, y = 2, w = 3, h = 2 }]
""".toByteArray()
        writeAtomically(layout, original)
        PersonalUpgrade.preserveLayout(manifest, layout)
        assertArrayEquals(original, layout.readBytes())
        assertArrayEquals(original, backup.readBytes())
        layout.writeText("[[page]]\ntiles = []")
        PersonalUpgrade.preserveLayout(manifest, layout)
        assertArrayEquals(original, backup.readBytes())
    }

    @Test fun anAbsentLayoutDoesNotMakeABackupOfTheLaterStockLayout() {
        personalManifest()
        PersonalUpgrade.preserveLayout(manifest, layout)
        writeAtomically(layout, "stock layout".toByteArray())
        PersonalUpgrade.preserveLayout(manifest, layout)
        assertFalse(backup.exists())
    }

    @Test fun ignoresAnExistingStockLayout() {
        writeAtomically(layout, "stock layout".toByteArray())
        PersonalUpgrade.preserveLayout(manifest, layout)
        assertFalse(backup.exists())
    }

    @Test fun keepsTheOriginalAndRetriesWhenTheBackupCannotBeReplaced() {
        personalManifest()
        val original = "personal layout".toByteArray()
        writeAtomically(layout, original)
        assertTrue(backup.mkdir())
        assertThrows(IllegalStateException::class.java) { PersonalUpgrade.preserveLayout(manifest, layout) }
        assertArrayEquals(original, layout.readBytes())
        assertTrue(backup.delete())
        PersonalUpgrade.preserveLayout(manifest, layout)
        assertArrayEquals(original, backup.readBytes())
    }
}
